package dev.jesse.jonesmod.gui;

import dev.jesse.jonesmod.config.DungeonMapConfig;
import dev.jesse.jonesmod.config.DungeonMapConfig.Position;
import dev.jesse.jonesmod.config.DungeonMapConfig.Settings;
import dev.jesse.jonesmod.dungeon.DungeonMap;
import dev.jesse.jonesmod.dungeon.DungeonMapHud;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

public final class DungeonMapSettingsScreen extends Screen {
    private static final int ROW = 22;
    private static final int PANEL_HEIGHT = 160;

    private final Screen parent;
    private final DungeonMapConfig config;
    private final DungeonMap dungeonMap;
    private boolean enabled;
    private boolean hideInBoss;
    private boolean markers;
    private boolean border;
    private int size;
    private int opacity;
    private Position position;

    private int left;
    private int top;
    private int controlWidth;
    private int previewSize;
    private boolean saveFailed;

    public DungeonMapSettingsScreen(Screen parent, DungeonMapConfig config, DungeonMap dungeonMap) {
        super(Component.literal("Dungeon map"));
        this.parent = parent;
        this.config = config;
        this.dungeonMap = dungeonMap;
        var settings = config.settings();
        enabled = settings.enabled();
        hideInBoss = settings.hideInBoss();
        markers = settings.markers();
        border = settings.border();
        size = settings.size();
        opacity = settings.opacity();
        position = settings.position();
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(350, width - 16);
        previewSize = Math.clamp(panelWidth - 224, 0, 126);
        if (previewSize < 52) {
            previewSize = 0;
        }
        controlWidth = previewSize == 0 ? panelWidth - 16 : panelWidth - previewSize - 24;
        left = (width - panelWidth) / 2 + 8;
        top = Math.max(4, (height - PANEL_HEIGHT) / 2);
        int half = (controlWidth - 4) / 2;
        int right = left + half + 4;

        toggle("Show map", left, 20, half, enabled, value -> enabled = value);
        toggle("Hide in boss", right, 20, controlWidth - half - 4, hideInBoss, value -> hideInBoss = value);
        toggle("Markers", left, 20 + ROW, half, markers, value -> markers = value);
        toggle("Border", right, 20 + ROW, controlWidth - half - 4, border, value -> border = value);
        slider(20 + ROW * 2, Settings.MIN_SIZE, Settings.MAX_SIZE, size,
            value -> "Map size: " + value + " px", value -> size = value);
        slider(20 + ROW * 3, 0, 100, opacity, value -> "Background: " + value + "%", value -> opacity = value);
        button("Move on HUD", left, 20 + ROW * 4, controlWidth,
            () -> minecraft.setScreen(new DungeonMapPositionScreen(this, dungeonMap, draft(), value -> position = value)));
        button("Cancel", left, 20 + ROW * 5, half, this::onClose);
        button("Save", right, 20 + ROW * 5, controlWidth - half - 4, this::save);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int right = left + controlWidth + (previewSize == 0 ? 0 : previewSize + 8);
        graphics.fill(left - 8, top - 4, right + 8, top + PANEL_HEIGHT + 8, 0xEC11141A);
        graphics.text(font, title, left, top + 4, 0xFF9ED9E4, false);
        if (previewSize > 0) {
            var map = dungeonMap.mapForDisplay(minecraft, false, markers);
            graphics.text(font, map == null ? "Example" : "Live map", right - previewSize, top + 4, 0xFFABB6C2, false);
            int side = Math.round(previewSize * (size / (float) Settings.MAX_SIZE));
            var bounds = new DungeonMapHud.Bounds(right - previewSize + (previewSize - side) / 2,
                top + 20 + (previewSize - side) / 2, side);
            DungeonMapHud.draw(graphics, bounds, draft(), map);
        }
        String status = saveFailed ? "Could not save the map settings." : dungeonMap.previewStatus(minecraft);
        graphics.text(font, status, left, top + PANEL_HEIGHT - 2, saveFailed ? 0xFFFFA4A4 : 0xFFABB6C2, false);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private Settings draft() {
        return new Settings(enabled, hideInBoss, markers, border, size, opacity, position);
    }

    private void save() {
        if (config.save(draft())) {
            onClose();
        } else {
            saveFailed = true;
        }
    }

    private void toggle(String label, int x, int y, int width, boolean current, Consumer<Boolean> change) {
        addRenderableWidget(CycleButton.onOffBuilder(current)
            .create(x, top + y, width, 20, Component.literal(label), (button, value) -> change.accept(value)));
    }

    private void button(String label, int x, int y, int width, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label), button -> action.run())
            .bounds(x, top + y, width, 20).build());
    }

    private void slider(int y, int min, int max, int current, IntFunction<String> label, IntConsumer change) {
        addRenderableWidget(new AbstractSliderButton(left, top + y, controlWidth, 20,
            Component.literal(label.apply(current)), (current - min) / (double) (max - min)) {
            @Override
            protected void updateMessage() {
                setMessage(Component.literal(label.apply(selected())));
            }

            @Override
            protected void applyValue() {
                change.accept(selected());
            }

            private int selected() {
                return min + (int) Math.round(value * (max - min));
            }
        });
    }
}
