package dev.jesse.jonesmod;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.jesse.jonesmod.activity.ActivitySync;
import dev.jesse.jonesmod.activity.NearbyPlayers;
import dev.jesse.jonesmod.config.SpotifyConfig;
import dev.jesse.jonesmod.config.DungeonMapConfig;
import dev.jesse.jonesmod.dungeon.DungeonMap;
import dev.jesse.jonesmod.dungeon.DungeonSecretSync;
import dev.jesse.jonesmod.gui.SpotifySettingsScreen;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.util.function.Consumer;
import java.util.function.Function;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

final class SpotifyCommands {
    private SpotifyCommands() {
    }

    static void register(SpotifyConfig config, ActivitySync activity, Consumer<Screen> openScreen,
                         Function<Screen, Screen> mapSettings, DungeonSecretSync dungeonSync,
                         DungeonMap dungeonMap, DungeonMapConfig dungeonConfig) {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            Command<FabricClientCommandSource> openSettings = context -> {
                openScreen.accept(new SpotifySettingsScreen(config, activity, mapSettings));
                return 1;
            };
            var spotify = literal("spotify").executes(openSettings);

            spotify.then(literal("enable").executes(context -> {
                var source = context.getSource();
                Runnable enable = () -> change(source, activity, config.setEnabled(true), "Spotify widgets enabled.");
                if (config.sharing()) {
                    confirm(source, openScreen, "Enable widgets and resume sharing your listening activity?", enable);
                } else {
                    enable.run();
                }
                return 1;
            }));
            spotify.then(literal("disable").executes(context ->
                change(context.getSource(), activity, config.setEnabled(false), "Spotify integration disabled.")));
            spotify.then(literal("connect").executes(context -> {
                var source = context.getSource();
                activity.connect(source.getClient(), response ->
                    connectLink(source, response), error -> feedback(source, error));
                return 1;
            }));
            spotify.then(literal("disconnect").executes(context -> {
                var source = context.getSource();
                confirm(source, openScreen, "Disconnect your Spotify account?",
                    () -> activity.disconnect(source.getClient(), () -> feedback(source, "Spotify disconnected."),
                        error -> feedback(source, error)));
                return 1;
            }));
            spotify.then(literal("share")
                .then(literal("on").executes(context -> {
                    var source = context.getSource();
                    confirm(source, openScreen, "Share your Spotify listening activity?",
                        () -> change(source, activity, config.setSharing(true), "Listening sharing enabled."));
                    return 1;
                }))
                .then(literal("off").executes(context ->
                    change(context.getSource(), activity, config.setSharing(false), "Listening sharing disabled."))));
            spotify.then(literal("track").then(argument("player", StringArgumentType.word()).executes(context ->
                showTrack(context.getSource(), activity, StringArgumentType.getString(context, "player")))));

            dispatcher.register(literal("jonesmod").executes(openSettings).then(spotify)
                .then(dungeonSync.command())
                .then(literal("dungeonmap")
                    .executes(context -> {
                        openScreen.accept(mapSettings.apply(null));
                        return 1;
                    })
                    .then(literal("status").executes(context -> {
                        var source = context.getSource();
                        return feedback(source, dungeonMap.splitStatus(source.getClient(),
                            dungeonConfig.settings().enabled(), config.backendUrl()));
                    }))
                    .then(literal("test").executes(context -> {
                        var source = context.getSource();
                        return DungeonMap.testSplits(source.getClient(), activity, config.backendUrl(),
                            message -> feedback(source, message));
                    }))
                    .then(literal("testclear").executes(context -> {
                        var source = context.getSource();
                        if (config.backendUrl().isBlank()) {
                            return feedback(source, "Set the backend URL in /jonesmod.");
                        }
                        boolean sent = activity.planDungeonClear(source.getClient(), java.util.Map.of("check", true),
                            result -> feedback(source, result.get("message").getAsString()),
                            error -> feedback(source, error));
                        return feedback(source, sent ? "Checking the clear priority backend."
                            : "Backend busy. Try the check again shortly.");
                    }))));
        });
    }

    private static void confirm(FabricClientCommandSource source, Consumer<Screen> openScreen,
                                String question, Runnable action) {
        openScreen.accept(new ConfirmScreen(confirmed -> {
            source.getClient().setScreen(null);
            if (confirmed) {
                action.run();
            }
        }, Component.literal(question), Component.empty()));
    }

    private static int change(FabricClientCommandSource source, ActivitySync activity, boolean saved, String message) {
        activity.refresh();
        return feedback(source, saved ? message : message + " The setting could not be saved for the next launch.");
    }

    private static void connectLink(FabricClientCommandSource source, URI url) {
        feedback(source, "Sharing is optional. Authorize only for your own Minecraft account.");
        clickable(source, "Connect Spotify in your browser", url);
    }

    private static int showTrack(FabricClientCommandSource source, ActivitySync activity, String username) {
        for (var player : NearbyPlayers.find(source.getClient())) {
            if (player.getGameProfile().name().equalsIgnoreCase(username)) {
                var track = activity.cache().get(player.getUUID());
                if (track != null) {
                    String label = track.title() + " - " + track.artist() + " | Open on Spotify";
                    clickable(source, label, track.spotifyUrl());
                    return 1;
                }
            }
        }
        return feedback(source, "No shared track from that nearby player.");
    }

    private static void clickable(FabricClientCommandSource source, String label, URI uri) {
        source.sendFeedback(Component.literal(label).withStyle(style ->
            style.withColor(0x70D6A6).withUnderlined(true).withClickEvent(new ClickEvent.OpenUrl(uri))));
    }

    private static int feedback(FabricClientCommandSource source, String text) {
        source.sendFeedback(Component.literal("[jonesmod] " + text));
        return 1;
    }
}
