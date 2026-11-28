package dev.jesse.jonesmod.dungeon;

import com.google.gson.JsonObject;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.jesse.jonesmod.activity.ActivitySync;
import dev.jesse.jonesmod.config.DungeonMapConfig;
import dev.jesse.jonesmod.config.SpotifyConfig;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.word;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class DungeonSecretSync {
    private static final Pattern CODE = Pattern.compile("[a-fA-F0-9]{32}");
    private static final long POLL_INTERVAL = TimeUnit.SECONDS.toNanos(4);
    private static final long CLOCK_STALL = TimeUnit.SECONDS.toNanos(6);

    private final ActivitySync backend;
    private final SpotifyConfig config;
    private final DungeonMapConfig mapConfig;
    private final DungeonMap map;
    private Run run;
    private ClientLevel pausedLevel;
    private long nextPoll;
    private long clockChangedAt;
    private int lastElapsed = -1;
    private boolean reportedFailure;
    private String status = "Waiting to contact the dungeon relay.";

    public DungeonSecretSync(ActivitySync backend, SpotifyConfig config, DungeonMapConfig mapConfig, DungeonMap map) {
        this.backend = backend;
        this.config = config;
        this.mapConfig = mapConfig;
        this.map = map;
    }

    public LiteralArgumentBuilder<FabricClientCommandSource> command() {
        return literal("dungeonsync")
            .then(literal("status").executes(context -> {
                var source = context.getSource();
                source.sendFeedback(Component.literal("[jonesmod] " + status(source.getClient())));
                return 1;
            }))
            .then(literal("rooms").executes(context -> showRooms(context.getSource())))
            .then(literal("create").executes(context -> {
                var source = context.getSource();
                String code = UUID.randomUUID().toString().replace("-", "");
                if (!start(source, code)) {
                    return 0;
                }
                String invite = "/jonesmod dungeonsync join " + code;
                source.sendFeedback(Component.literal("[jonesmod] Click to copy the invite for this run.")
                    .withStyle(style -> style.withClickEvent(new ClickEvent.CopyToClipboard(invite))));
                return 1;
            }))
            .then(literal("join").then(argument("code", word()).executes(context ->
                start(context.getSource(), getString(context, "code")) ? 1 : 0)))
            .then(literal("leave").executes(context -> {
                stop();
                var source = context.getSource();
                pausedLevel = map.runActive(source.getClient()) ? source.getClient().level : null;
                source.sendFeedback(Component.literal("[jonesmod] Dungeon secret sync stopped for this run."));
                return 1;
            }));
    }

    private int showRooms(FabricClientCommandSource source) {
        if (!map.runActive(source.getClient())) {
            source.sendFeedback(Component.literal("[jonesmod] Waiting for a Catacombs run."));
            return 0;
        }
        var rooms = map.roomLabels().roomStatuses();
        if (rooms.isEmpty()) {
            source.sendFeedback(Component.literal("[jonesmod] No room secret counts yet."));
            return 0;
        }
        source.sendFeedback(Component.literal("[jonesmod] Room secrets (found/total)\n" + String.join("  |  ", rooms)));
        return 1;
    }

    private String status(Minecraft client) {
        if (config.backend() == null) {
            return "Set the Jonesmod backend URL first.";
        }
        if (run != null) {
            var player = client.player;
            String progress = player == null ? null : map.roomLabels().progressAt(player.getX(), player.getZ());
            return progress == null ? status : status + " Current room secrets: " + progress + ".";
        }
        if (!mapConfig.settings().automaticSecretSync()) {
            return "Auto-sync is off.";
        }
        if (!map.runActive(client)) {
            return "Waiting for a Catacombs run.";
        }
        if (pausedLevel == client.level) {
            return "Sync is paused for this run.";
        }
        var identity = map.runIdentity(client);
        if (identity == null) {
            return "Waiting for Hypixel's instance ID or dungeon timer.";
        }
        return identity.elapsed() == 0 ? "Waiting for the dungeon timer to start." : status;
    }

    private boolean start(FabricClientCommandSource source, String code) {
        var client = source.getClient();
        URI url = config.backend();
        if (!CODE.matcher(code).matches() || !map.runActive(client) || url == null) {
            source.sendError(Component.literal("Dungeon sync needs a valid run code, a configured backend and an active Catacombs run."));
            return false;
        }
        stop();
        run = new Run(client.level, url, hashScope(code.toLowerCase(Locale.ROOT)), false);
        nextPoll = System.nanoTime();
        source.sendFeedback(Component.literal("[jonesmod] Sharing room secret counts for this dungeon run."));
        return true;
    }

    public void tick(Minecraft client) {
        boolean automatic = mapConfig.settings().automaticSecretSync();
        URI url = config.backend();
        boolean inDungeon = map.runActive(client);
        if (!automatic || pausedLevel != client.level || !inDungeon) {
            pausedLevel = null;
        }
        if (run != null && (run.level() != client.level || !inDungeon || !run.backend().equals(url)
            || (run.automatic() && !automatic))) {
            stop();
        }
        if (run == null && (!automatic || url == null || !inDungeon || pausedLevel != null)) {
            return;
        }

        long now = System.nanoTime();
        if (now - nextPoll < 0) {
            return;
        }
        Map<String, ?> body;
        if (run == null || run.automatic()) {
            var identity = map.runIdentity(client);
            if (identity == null || identity.elapsed() == 0) {
                status = "Waiting for Hypixel's instance ID or dungeon timer.";
                nextPoll = now + TimeUnit.SECONDS.toNanos(1);
                return;
            }
            String scope = hashScope(identity.key());
            boolean changedRun = run != null && (!run.scope().equals(scope) || identity.elapsed() + 8 < lastElapsed);
            if (changedRun) {
                map.roomLabels().reset();
            }
            if (run == null || changedRun) {
                stop();
                run = new Run(client.level, url, scope, true);
            }
            if (identity.elapsed() != lastElapsed) {
                lastElapsed = identity.elapsed();
                clockChangedAt = now;
            } else if (now - clockChangedAt > CLOCK_STALL) {
                status = "Waiting for Hypixel's dungeon timer to advance.";
                nextPoll = now + TimeUnit.SECONDS.toNanos(1);
                return;
            }
            body = Map.of("instance", scope, "elapsed", identity.elapsed(), "rooms", map.roomLabels().observedRooms());
        } else {
            body = Map.of("scope", run.scope(), "rooms", map.roomLabels().observedRooms());
        }
        Run current = run;
        if (backend.syncDungeonRooms(client, body, response -> {
            if (run == current && current.level() == client.level && map.runActive(client)) {
                int counts = apply(response);
                status = counts == 0 ? "Relay connected. No room counts yet."
                    : "Relay connected. It returned " + counts + " room count(s).";
                reportedFailure = false;
            }
        }, error -> {
            if (run == current && !reportedFailure) {
                reportedFailure = true;
                status = "Could not reach the dungeon relay. Retrying automatically.";
                ActivitySync.message(client, "Dungeon secret sync could not reach the relay. Retrying automatically.");
            }
        })) {
            nextPoll = now + POLL_INTERVAL;
        } else {
            nextPoll = now + TimeUnit.SECONDS.toNanos(1);
        }
    }

    private int apply(JsonObject response) {
        var observations = new ArrayList<DungeonRoomLabels.ObservedRoom>();
        var rooms = response.getAsJsonArray("rooms");
        if (rooms == null || rooms.size() > 36) {
            return 0;
        }
        for (var entry : rooms) {
            var room = entry.getAsJsonObject();
            var observation = new DungeonRoomLabels.ObservedRoom(room.get("cell").getAsInt(),
                room.get("found").getAsInt(), room.get("total").getAsInt());
            if (observation.valid()) {
                observations.add(observation);
            }
        }
        map.roomLabels().replaceSharedSecrets(observations);
        return observations.size();
    }

    private void stop() {
        run = null;
        nextPoll = System.nanoTime();
        lastElapsed = -1;
        reportedFailure = false;
        status = "Waiting to contact the dungeon relay.";
        map.roomLabels().replaceSharedSecrets(List.of());
    }

    private static String hashScope(String identity) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(identity.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private record Run(ClientLevel level, URI backend, String scope, boolean automatic) {}
}
