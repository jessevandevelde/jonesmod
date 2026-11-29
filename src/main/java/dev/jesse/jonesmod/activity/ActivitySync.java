package dev.jesse.jonesmod.activity;

import com.google.gson.JsonObject;
import dev.jesse.jonesmod.api.ApiFailure;
import dev.jesse.jonesmod.api.SpotifyApi;
import dev.jesse.jonesmod.auth.MinecraftSession;
import dev.jesse.jonesmod.config.SpotifyConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

public final class ActivitySync {
    private final SpotifyConfig config;
    private SpotifyApi api;
    private final MinecraftSession session = new MinecraftSession();
    private final ListeningCache cache = new ListeningCache();

    private long nextPoll;
    private long backendBackoffUntil;
    private String serverAddress;
    private String scope;
    private boolean busy;
    private boolean stopPending;
    private boolean shared;
    private String lastNotice;

    public ActivitySync(SpotifyConfig config) {
        this.config = config;
        this.api = config.backend() == null ? null : new SpotifyApi(config.backend());
    }

    public ListeningCache cache() {
        return cache;
    }

    public boolean syncDungeonRooms(Minecraft client, Object updates, Consumer<JsonObject> received,
                                    Consumer<String> failed) {
        if (api == null || busy || System.nanoTime() < backendBackoffUntil) {
            return false;
        }
        run(client, token -> api.post("dungeon/rooms", token, updates), received, failed);
        return true;
    }

    public boolean predictDungeonSplits(Minecraft client, Object observations, Consumer<JsonObject> received,
                                        Consumer<String> failed) {
        return dungeonRequest(client, "dungeon/splits", observations, received, failed);
    }

    public boolean planDungeonClear(Minecraft client, Object observations, Consumer<JsonObject> received,
                                    Consumer<String> failed) {
        return dungeonRequest(client, "dungeon/clear", observations, received, failed);
    }

    private boolean dungeonRequest(Minecraft client, String route, Object observations, Consumer<JsonObject> received,
                                   Consumer<String> failed) {
        if (api == null || busy || System.nanoTime() < backendBackoffUntil) {
            return false;
        }
        run(client, token -> api.post(route, token, observations), received, failed, true);
        return true;
    }

    public void tick(Minecraft client) {
        if (api == null) {
            return;
        }

        var server = client.getCurrentServer();
        String address = client.level == null || server == null ? null : server.ip.strip().toLowerCase(Locale.ROOT);
        if (!Objects.equals(serverAddress, address)) {
            serverAddress = address;
            scope = address == null ? null : hashAddress(address);
            refresh();
        }

        long now = System.nanoTime();
        if (busy || now < backendBackoffUntil) {
            return;
        }
        if (stopPending) {
            stop(client);
            return;
        }
        if (!config.enabled() || scope == null || now < nextPoll) {
            return;
        }

        nextPoll = now + TimeUnit.SECONDS.toNanos(5);
        Set<String> nearby = new LinkedHashSet<>();
        NearbyPlayers.find(client).forEach(player -> nearby.add(ListeningCache.compact(player.getUUID())));
        boolean sharing = config.sharing();
        if (nearby.isEmpty() && !sharing) {
            cache.clear();
            return;
        }

        String requestedScope = scope;
        Set<String> expectedTracks = new LinkedHashSet<>(nearby);
        if (sharing && client.player != null) {
            expectedTracks.add(ListeningCache.compact(client.player.getUUID()));
        }
        shared |= sharing;
        run(client, token -> api.post("activity", token,
            Map.of("scope", requestedScope, "sharing", sharing, "nearby", nearby)), response -> {
                if (config.enabled() && requestedScope.equals(scope) && !stopPending) {
                    cache.replace(response.getAsJsonArray("tracks"), expectedTracks, now);
                    if (sharing && config.sharing()) {
                        reportPlayback(client, response);
                    }
                }
            }, null);
    }

    public void refresh() {
        cache.clear();
        nextPoll = 0;
        lastNotice = null;
        if (shared) {
            stopPending = true;
        }
    }

    public String changeBackend(URI backend) {
        if (Objects.equals(config.backend(), backend) && (backend != null || config.backendUrl().isBlank())) {
            return null;
        } else if (busy) {
            return "A request is running. Try saving again in a moment.";
        } else if (!config.setBackend(backend)) {
            return "Could not save the backend address.";
        }

        String token = session.existing();
        if (api != null && token != null && shared) {
            api.delete("activity", token);
        }
        api = backend == null ? null : new SpotifyApi(backend);
        session.clear();
        shared = false;
        stopPending = false;
        backendBackoffUntil = 0;
        refresh();
        return null;
    }

    public void connect(Minecraft client, Consumer<URI> opened, Consumer<String> failed) {
        interactive(client, token -> api.post("spotify/connect", token, Map.of()), response -> {
            URI url = URI.create(response.get("url").getAsString());
            if ("https".equals(url.getScheme()) && "accounts.spotify.com".equals(url.getHost())
                && "/authorize".equals(url.getPath()) && url.getPort() == -1
                && url.getUserInfo() == null && url.getFragment() == null) {
                opened.accept(url);
            } else {
                failed.accept("The backend returned an invalid Spotify sign-in link.");
            }
        }, failed);
    }

    public void checkConnection(Minecraft client, Consumer<Boolean> result, Consumer<String> failed) {
        interactive(client, token -> api.get("spotify/connection", token),
            response -> result.accept(response.get("linked").getAsBoolean()), failed);
    }

    public void disconnect(Minecraft client, Runnable finished, Consumer<String> failed) {
        interactive(client, token -> api.delete("spotify/connection", token), response -> {
            shared = false;
            stopPending = false;
            refresh();
            finished.run();
        }, failed);
    }

    private void interactive(Minecraft client, Function<String, CompletableFuture<JsonObject>> request,
                             Consumer<JsonObject> success, Consumer<String> failed) {
        if (api == null) {
            failed.accept("Save the backend URL first.");
        } else if (busy || System.nanoTime() < backendBackoffUntil) {
            failed.accept("Spotify service is busy. Try again shortly.");
        } else {
            run(client, request, success, failed);
        }
    }

    private void stop(Minecraft client) {
        stopPending = false;
        shared = false;
        String token = session.existing();
        if (token != null) {
            run(client, ignored -> api.delete("activity", token), ignored -> { }, null);
        }
    }

    private void run(Minecraft client, Function<String, CompletableFuture<JsonObject>> request,
                     Consumer<JsonObject> success, Consumer<String> failed) {
        run(client, request, success, failed, false);
    }

    private void run(Minecraft client, Function<String, CompletableFuture<JsonObject>> request,
                     Consumer<JsonObject> success, Consumer<String> failed, boolean optionalRoute) {
        busy = true;
        session.get(client, api).thenCompose(request).thenAcceptAsync(success, client)
            .whenCompleteAsync((ignored, error) -> {
                busy = false;
                if (error == null) {
                    return;
                }
                Throwable cause = error.getCause() == null ? error : error.getCause();
                int delay = 15;
                if (cause instanceof ApiFailure failure) {
                    if (optionalRoute && failure.status() != 401) {
                        failed.accept(failure.status() == 404 ? "This backend does not have that dungeon endpoint."
                            : "Dungeon request failed (HTTP " + failure.status() + ").");
                        return;
                    }
                    if (failure.status() == 401) {
                        session.clear();
                    }
                    delay = Math.max(delay, failure.retryAfter());
                }
                backendBackoffUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(delay);
                if (failed != null) {
                    failed.accept(optionalRoute && cause instanceof ApiFailure failure
                        ? "Dungeon authentication failed (HTTP " + failure.status() + ")."
                        : "Backend unavailable or Minecraft account could not be verified.");
                }
            }, client);
    }

    private void reportPlayback(Minecraft client, JsonObject response) {
        var status = response.get("status");
        String notice = !response.get("linked").getAsBoolean()
            ? "Link Spotify with /jonesmod spotify connect before sharing."
            : status != null && !status.isJsonNull() && status.getAsString().equals("spotify_access_denied")
                ? "Spotify rejected playback access. Ask the app owner to check the Spotify allowlist."
                : null;
        if (notice != null && !notice.equals(lastNotice)) {
            message(client, notice);
        }
        lastNotice = notice;
    }

    public static void message(Minecraft client, String text) {
        if (client.player != null) {
            client.player.sendSystemMessage(Component.literal("[jonesmod] " + text));
        }
    }

    private static String hashAddress(String address) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(address.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
