package dev.jesse.jonesmod;

import dev.jesse.jonesmod.activity.ActivitySync;
import dev.jesse.jonesmod.config.DungeonMapConfig;
import dev.jesse.jonesmod.config.SpotifyConfig;
import dev.jesse.jonesmod.dungeon.DungeonMap;
import dev.jesse.jonesmod.dungeon.DungeonMapHud;
import dev.jesse.jonesmod.dungeon.DungeonSecretSync;
import dev.jesse.jonesmod.gui.DungeonMapSettingsScreen;
import dev.jesse.jonesmod.render.ListeningWidgetRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class JonesModClient implements ClientModInitializer {
    private static JonesModClient instance;

    private ActivitySync activity;
    private DungeonMap dungeonMap;
    private Screen requestedScreen;
    private ListeningWidgetRenderer renderer;

    @Override
    public void onInitializeClient() {
        SpotifyConfig config = SpotifyConfig.load();
        DungeonMapConfig dungeonConfig = DungeonMapConfig.load();
        dungeonMap = new DungeonMap();
        DungeonMapHud.register(dungeonConfig, dungeonMap);
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {
                dungeonMap.onMessage(Minecraft.getInstance(), message);
            }
        });
        ClientReceiveMessageEvents.GAME_CANCELED.register((message, overlay) -> {
            if (!overlay) {
                dungeonMap.onMessage(Minecraft.getInstance(), message);
            }
        });
        renderer = new ListeningWidgetRenderer(config);
        activity = new ActivitySync(config);
        var dungeonSync = new DungeonSecretSync(activity, config, dungeonConfig, dungeonMap);
        SpotifyCommands.register(config, activity, screen -> requestedScreen = screen,
            parent -> new DungeonMapSettingsScreen(parent, dungeonConfig, dungeonMap), dungeonSync,
            dungeonMap, dungeonConfig);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            activity.tick(client);
            dungeonMap.tick(client, dungeonConfig.settings());
            dungeonSync.tick(client);
            dungeonMap.updateSplits(client, dungeonConfig.settings(), activity, config.backendUrl());
            if (requestedScreen != null && client.screen == null) {
                Screen screen = requestedScreen;
                requestedScreen = null;
                if (client.player != null) {
                    client.setScreenAndShow(screen);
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

    public DungeonMap dungeonMap() {
        return dungeonMap;
    }

    public ListeningWidgetRenderer renderer() {
        return renderer;
    }
}
