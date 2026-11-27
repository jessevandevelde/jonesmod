package dev.jesse.jonesmod.activity;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.Entity;

import java.util.Comparator;
import java.util.List;

public final class NearbyPlayers {
    private static final double RANGE_SQUARED = 16 * 16;

    private NearbyPlayers() {
    }

    public static List<AbstractClientPlayer> find(Minecraft client) {
        if (client.level == null || client.player == null || client.getCameraEntity() == null) {
            return List.of();
        }

        Entity camera = client.getCameraEntity();
        return client.level.players().stream()
            .filter(player -> player != client.player && player != camera && !player.isSpectator())
            .filter(player -> !player.isInvisibleTo(client.player) && camera.distanceToSqr(player) <= RANGE_SQUARED)
            .sorted(Comparator.comparingDouble(camera::distanceToSqr))
            .limit(32)
            .map(player -> (AbstractClientPlayer) player)
            .toList();
    }
}
