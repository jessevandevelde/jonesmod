package dev.jesse.jonesmod.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class SpotifyConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("jonesmod-spotify.json");

    private String backendUrl = "";
    private boolean enabled = true;
    private boolean sharing = false;
    private WidgetPosition widgetPosition = WidgetPosition.DEFAULT;

    public static SpotifyConfig load() {
        if (Files.isRegularFile(PATH)) {
            try (var reader = Files.newBufferedReader(PATH)) {
                SpotifyConfig config = GSON.fromJson(reader, SpotifyConfig.class);
                if (config != null) {
                    return config;
                }
            } catch (IOException | RuntimeException exception) {
                LoggerFactory.getLogger("jonesmod").warn("Could not read the Spotify settings.", exception);
                return new SpotifyConfig();
            }
        }

        SpotifyConfig config = new SpotifyConfig();
        config.save();
        return config;
    }

    public URI backend() {
        return parseBackend(backendUrl);
    }

    public String backendUrl() {
        return backendUrl == null ? "" : backendUrl;
    }

    public boolean setBackend(URI backend) {
        String previous = backendUrl;
        boolean wasSharing = sharing;
        backendUrl = backend == null ? "" : backend.toString();
        sharing = false;
        if (save()) {
            return true;
        }
        backendUrl = previous;
        sharing = wasSharing;
        return false;
    }

    public static URI parseBackend(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(input.strip().replaceAll("/+$", "") + "/");
            boolean https = "https".equalsIgnoreCase(uri.getScheme());
            boolean loopback = "http".equalsIgnoreCase(uri.getScheme()) && "127.0.0.1".equals(uri.getHost());
            if ((https || loopback) && uri.getHost() != null
                && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // Leave integration inactive until the URL is corrected.
        }
        return null;
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean sharing() {
        return sharing;
    }

    public boolean setEnabled(boolean value) {
        enabled = value;
        return save();
    }

    public boolean setSharing(boolean value) {
        sharing = value;
        return save();
    }

    public WidgetPosition widgetPosition() {
        return widgetPosition == null ? WidgetPosition.DEFAULT : widgetPosition;
    }

    public boolean setWidgetPosition(WidgetPosition position) {
        WidgetPosition previous = widgetPosition;
        widgetPosition = position;
        if (save()) {
            return true;
        }
        widgetPosition = previous;
        return false;
    }

    private boolean save() {
        Path temporary = PATH.resolveSibling(PATH.getFileName() + ".tmp");
        try {
            Files.createDirectories(PATH.getParent());
            Files.writeString(temporary, GSON.toJson(this) + System.lineSeparator());
            Files.move(temporary, PATH, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException exception) {
            LoggerFactory.getLogger("jonesmod").warn("Could not save the Spotify settings.", exception);
            return false;
        }
    }
}
