package dev.jesse.jonesmod;

import dev.jesse.jonesmod.activity.ActivitySync;
import dev.jesse.jonesmod.config.SpotifyConfig;
import dev.jesse.jonesmod.gui.SpotifySettingsScreen;
import dev.jesse.jonesmod.render.ListeningWidgetRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

public final class JonesModClient implements ClientModInitializer {
    private static JonesModClient instance;

    private ActivitySync activity;
    private Screen requestedScreen;
    private final ListeningWidgetRenderer renderer = new ListeningWidgetRenderer();

    @Override
    public void onInitializeClient() {
        SpotifyConfig config = SpotifyConfig.load();
        activity = new ActivitySync(config);
        SpotifyCommands.register(config, activity, screen -> requestedScreen = screen);
        KeyMapping settingsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.jonesmod.spotify_settings", GLFW.GLFW_KEY_K, KeyMapping.Category.MISC));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            activity.tick(client);
            while (settingsKey.consumeClick()) {
                if (client.screen == null && client.player != null) {
                    requestedScreen = new SpotifySettingsScreen(config, activity);
                }
            }
            if (requestedScreen != null && client.screen == null) {
                Screen screen = requestedScreen;
                requestedScreen = null;
                if (client.player != null) {
                    client.setScreen(screen);
                }
            }
        });
        instance = this;
    }

    public static JonesModClient instance() {
        return instance;
    }

    public ActivitySync activity() {
        return activity;
    }

    public ListeningWidgetRenderer renderer() {
        return renderer;
    }
}
