package dev.jesse.jonesmod.gui;

import dev.jesse.jonesmod.config.DungeonMapConfig.Position;
import dev.jesse.jonesmod.config.DungeonMapConfig.Settings;
import dev.jesse.jonesmod.dungeon.DungeonMap;
import dev.jesse.jonesmod.dungeon.DungeonMapHud;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

public final class DungeonMapPositionScreen extends Screen {
    private final Screen parent;
    private final DungeonMap dungeonMap;
    private final Settings settings;
    private final Consumer<Position> apply;
    private Position position;
    private boolean dragging;
    private double grabX;
    private double grabY;

    DungeonMapPositionScreen(Screen parent, DungeonMap dungeonMap, Settings settings, Consumer<Position> apply) {
        super(Component.literal("Drag the dungeon map"));
        this.parent = parent;
        this.dungeonMap = dungeonMap;
        this.settings = settings;
        this.apply = apply;
        position = settings.position();
    }

    @Override
    protected void init() {
        int x = width / 2 - 62;
        int y = height - 26;
        addRenderableWidget(Button.builder(Component.literal("Reset"), button -> {
            position = Position.DEFAULT;
            apply.accept(position);
        }).bounds(x, y, 60, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(x + 64, y, 60, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        Settings preview = preview();
        var bounds = DungeonMapHud.bounds(width, height, preview);
        DungeonMapHud.draw(graphics, bounds, preview, dungeonMap.mapForDisplay(minecraft, false, preview.markers()));
        if (dragging || bounds.contains(mouseX, mouseY)) {
            graphics.outline(bounds.x(), bounds.y(), bounds.size(), DungeonMapHud.height(bounds.size(),
                preview), 0xFF9ED9E4);
        }
        graphics.centeredText(font, title, width / 2, height - 39, 0xFFFFFFFF);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        var bounds = DungeonMapHud.bounds(width, height, preview());
        if (event.button() == 0 && bounds.contains(event.x(), event.y())) {
            dragging = true;
            grabX = event.x() - bounds.x();
            grabY = event.y() - bounds.y();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (dragging && event.button() == 0) {
            var bounds = DungeonMapHud.bounds(width, height, preview());
            position = DungeonMapHud.position(width, height, bounds, event.x() - grabX, event.y() - grabY, preview());
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging && event.button() == 0) {
            dragging = false;
            apply.accept(position);
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public void removed() {
        if (dragging) {
            apply.accept(position);
            dragging = false;
        }
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private Settings preview() {
        return new Settings(settings.enabled(), settings.hideInBoss(), settings.markers(), settings.border(),
            settings.size(), settings.opacity(), position, settings.roomNames(), settings.extraInfo(),
            settings.automaticSecretSync(), settings.clear());
    }
}
