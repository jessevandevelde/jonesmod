package dev.jesse.jonesmod.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class DungeonMapConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("jonesmod-dungeon-map.json");

    private Settings settings = Settings.DEFAULT;

    public static DungeonMapConfig load() {
        DungeonMapConfig config = new DungeonMapConfig();
        if (Files.isRegularFile(PATH)) {
            try (var reader = Files.newBufferedReader(PATH)) {
                Settings saved = GSON.fromJson(reader, Settings.class);
                if (saved != null) {
                    config.settings = saved;
                }
            } catch (IOException | RuntimeException exception) {
                LoggerFactory.getLogger("jonesmod").warn("Could not read the dungeon map settings.", exception);
            }
        }
        return config;
    }

    public Settings settings() {
        return settings;
    }

    public boolean save(Settings value) {
        Path temporary = PATH.resolveSibling(PATH.getFileName() + ".tmp");
        try {
            Files.createDirectories(PATH.getParent());
            Files.writeString(temporary, GSON.toJson(value) + System.lineSeparator());
            Files.move(temporary, PATH, StandardCopyOption.REPLACE_EXISTING);
            settings = value;
            return true;
        } catch (IOException exception) {
            LoggerFactory.getLogger("jonesmod").warn("Could not save the dungeon map settings.", exception);
            return false;
        }
    }

    public record Settings(boolean enabled, boolean hideInBoss, boolean markers, boolean border,
                           int size, int opacity, Position position, boolean roomNames, boolean extraInfo,
                           boolean automaticSecretSync, ClearDisplay clear) {
        public static final int MIN_SIZE = 64;
        public static final int MAX_SIZE = 192;
        public static final Settings DEFAULT = new Settings(true, false, true, true, 128, 72, Position.DEFAULT,
            false, false, false, ClearDisplay.DEFAULT);

        public Settings {
            size = size == 0 ? 128 : Math.clamp(size, MIN_SIZE, MAX_SIZE);
            opacity = Math.clamp(opacity, 0, 100);
            position = position == null ? Position.DEFAULT : position;
            clear = clear == null ? ClearDisplay.DEFAULT : clear;
        }
    }

    public record ClearDisplay(boolean splitPredictions, boolean enabled, boolean predicted, boolean teammates,
                               boolean urgent, boolean routes, boolean objective, boolean confidence,
                               boolean debug, boolean history, boolean soloTesting) {
        public static final ClearDisplay DEFAULT = new ClearDisplay(true, false, true, true, true, false, true,
            false, false, false, false);

        public boolean priorityEnabled() {
            return enabled || soloTesting;
        }
    }

    public record Position(double x, double y) {
        public static final Position DEFAULT = new Position(0, 0);

        public Position {
            x = Double.isFinite(x) ? Math.clamp(x, 0.0, 1.0) : 0;
            y = Double.isFinite(y) ? Math.clamp(y, 0.0, 1.0) : 0;
        }
    }
}
