package dev.jesse.jonesmod.dungeon;

import dev.jesse.jonesmod.config.DungeonMapConfig;
import dev.jesse.jonesmod.config.DungeonMapConfig.Position;
import dev.jesse.jonesmod.config.DungeonMapConfig.Settings;
import dev.jesse.jonesmod.gui.DungeonMapPositionScreen;
import dev.jesse.jonesmod.gui.DungeonMapSettingsScreen;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public final class DungeonMapHud {
    private static final int MARGIN = 6;
    private static final int MAP_SIZE = 128;
    private static final int FOOTER_HEIGHT = 22;

    private DungeonMapHud() {
    }

    public static void register(DungeonMapConfig config, DungeonMap dungeonMap) {
        HudElementRegistry.addLast(
            Identifier.fromNamespaceAndPath("jonesmod", "dungeon_map"), (graphics, delta) -> {
                Minecraft client = Minecraft.getInstance();
                Settings settings = config.settings();
                if (client.options.hideGui || !settings.enabled() || client.screen instanceof DungeonMapSettingsScreen
                    || client.screen instanceof DungeonMapPositionScreen) {
                    return;
                }

                var map = dungeonMap.mapForDisplay(client, settings.hideInBoss(), settings.markers());
                if (map != null) {
                    draw(graphics, bounds(graphics.guiWidth(), graphics.guiHeight(), settings), settings, map);
                }
            });
    }

    public static Bounds bounds(int width, int height, Settings settings) {
        int availableHeight = height - 2 * MARGIN;
        availableHeight = availableHeight * MAP_SIZE / (MAP_SIZE + footer(settings));
        int size = Math.clamp(Math.min(width - 2 * MARGIN, availableHeight), 1, settings.size());
        return new Bounds(
            MARGIN + (int) Math.round(settings.position().x() * available(width, size)),
            MARGIN + (int) Math.round(settings.position().y() * available(height, height(size, settings))),
            size
        );
    }

    public static Position position(int width, int height, Bounds bounds, double x, double y, Settings settings) {
        int horizontal = available(width, bounds.size());
        int vertical = available(height, height(bounds.size(), settings));
        return new Position(
            horizontal == 0 ? settings.position().x() : (x - MARGIN) / horizontal,
            vertical == 0 ? settings.position().y() : (y - MARGIN) / vertical
        );
    }

    public static void draw(GuiGraphicsExtractor graphics, Bounds bounds, Settings settings, DungeonMap.View map) {
        int x = bounds.x();
        int y = bounds.y();
        int endX = x + bounds.size();
        int height = height(bounds.size(), settings);
        int endY = y + height;
        int alpha = Math.round(settings.opacity() * 255 / 100f);
        graphics.fill(x, y, endX, endY, (alpha << 24) | 0x10151D);

        graphics.enableScissor(x, y, endX, y + bounds.size());
        var pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(x, y).scale(bounds.size() / (float) MAP_SIZE);
            if (map == null) {
                drawExample(graphics, settings.markers(), settings.roomNames());
            } else {
                map.draw(graphics, settings.roomNames(), settings.clear());
            }
        } finally {
            pose.popMatrix();
            graphics.disableScissor();
        }

        if (settings.extraInfo()) {
            var lines = map == null ? DungeonMapStats.EXAMPLE : map.stats();
            pose.pushMatrix();
            pose.translate(x, y).scale(bounds.size() / (float) MAP_SIZE);
            drawStatLine(graphics, lines.first(), MAP_SIZE + 3);
            drawStatLine(graphics, lines.second(), MAP_SIZE + 12);
            pose.popMatrix();
        }

        if (map != null && settings.clear().priorityEnabled() && settings.clear().objective()) {
            Component objective = map.objective(settings.clear());
            if (objective != null) {
                int start = MAP_SIZE + (settings.extraInfo() ? FOOTER_HEIGHT : 0);
                pose.pushMatrix();
                pose.translate(x, y).scale(bounds.size() / (float) MAP_SIZE);
                drawStatLine(graphics, objective, start + 3);
                Component reason = map.reason();
                if (reason != null) {
                    drawStatLine(graphics, reason, start + 12);
                }
                pose.popMatrix();
            }
        }

        if (settings.border()) {
            graphics.outline(x, y, bounds.size(), height, 0xCC748193);
        }
    }

    public static int height(int size, boolean extraInfo) {
        return extraInfo ? size + Math.ceilDiv(size * FOOTER_HEIGHT, MAP_SIZE) : size;
    }

    public static int height(int size, Settings settings) {
        return size + Math.ceilDiv(size * footer(settings), MAP_SIZE);
    }

    private static int footer(Settings settings) {
        return (settings.extraInfo() ? FOOTER_HEIGHT : 0)
            + (settings.clear().priorityEnabled() && settings.clear().objective() ? FOOTER_HEIGHT : 0);
    }

    public static void drawSplitPreview(GuiGraphicsExtractor graphics, Bounds bounds, Settings settings) {
        var pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(bounds.x(), bounds.y()).scale(bounds.size() / (float) MAP_SIZE);
            graphics.fill(0, 0, MAP_SIZE, MAP_SIZE + FOOTER_HEIGHT, 0xFF10151D);
            drawExample(graphics, settings.markers(), settings.roomNames());
            graphics.nextStratum();
            DungeonClearOverlay.drawSelectedSplit(graphics, 69, 23, 20);
            drawStatLine(graphics, Component.literal("split exploration · ~5 rooms"), MAP_SIZE + 3);
            drawStatLine(graphics, Component.literal("Unoccupied unexplored area"), MAP_SIZE + 12);
        } finally {
            pose.popMatrix();
        }
    }

    private static void drawStatLine(GuiGraphicsExtractor graphics, Component line, int y) {
        var font = Minecraft.getInstance().font;
        float scale = Math.min(0.8f, 120f / Math.max(1, font.width(line)));
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(MAP_SIZE / 2f, y).scale(scale);
        graphics.centeredText(font, line, 0, 0, 0xFFFFFFFF);
        pose.popMatrix();
    }

    private static int available(int viewport, int size) {
        return Math.max(0, viewport - size - 2 * MARGIN);
    }

    private static void drawExample(GuiGraphicsExtractor graphics, boolean markers, boolean roomNames) {
        int normal = 0xFF805539;
        int unopened = 0xFF4A505B;
        graphics.fill(26, 63, 91, 69, normal);
        graphics.fill(83, 47, 89, 96, normal);
        graphics.fill(44, 30, 50, 67, normal);
        graphics.fill(63, 30, 86, 36, unopened);
        graphics.fill(102, 63, 112, 69, 0xFF18191D);
        graphics.fill(11, 56, 31, 76, 0xFF398452);
        graphics.fill(37, 56, 57, 76, normal);
        graphics.fill(63, 56, 103, 76, normal);
        graphics.fill(111, 56, 122, 76, 0xFF9D4048);
        graphics.fill(37, 23, 63, 43, 0xFF8055A0);
        graphics.fill(69, 23, 89, 43, unopened);
        graphics.fill(76, 86, 96, 106, 0xFFB17144);
        graphics.fill(77, 45, 95, 52, normal);

        drawExampleRoom(graphics, roomNames, "Red Green", "5/5", 47, 66, 20, 20, DungeonRoomLabels.SECRETS_COLOR);
        drawExampleRoom(graphics, roomNames, "Altar", "1/2", 83, 66, 40, 20, DungeonRoomLabels.CLEARED_COLOR);
        drawExampleRoom(graphics, roomNames, "Quiz", "0/1", 50, 33, 26, 20, DungeonRoomLabels.UNCLEARED_COLOR);
        if (markers) {
            graphics.fill(17, 64, 25, 71, 0xFF171D27);
            graphics.fill(18, 65, 24, 70, 0xFFF2F6FC);
            graphics.fill(20, 62, 22, 68, 0xFFF2F6FC);
            graphics.fill(84, 67, 91, 74, 0xFF171D27);
            graphics.fill(85, 68, 90, 73, 0xFF7DDCF6);
        }
    }

    private static void drawExampleRoom(GuiGraphicsExtractor graphics, boolean roomNames, String name, String progress,
                                        int x, int z, int width, int height, int color) {
        var font = Minecraft.getInstance().font;
        var area = new RoomLabelLayout.Area(x, z, width, height);
        var text = RoomLabelLayout.fit(roomNames ? name : null, progress, area, font.lineHeight, font::width);
        DungeonRoomLabels.drawLabel(graphics, font, text, area, color, 0);
    }

    public record Bounds(int x, int y, int size) {
        public boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + size && mouseY >= y && mouseY < y + size;
        }
    }
}
