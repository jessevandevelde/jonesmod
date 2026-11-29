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
    private static final int PANEL_HEIGHT = 204;
    private static final int SLIDER_SAVE_DELAY = 5;

    private final Screen parent;
    private final DungeonMapConfig config;
    private final DungeonMap dungeonMap;
    private boolean enabled;
    private boolean hideInBoss;
    private boolean markers;
    private boolean border;
    private boolean roomNames;
    private boolean extraInfo;
    private boolean automaticSecretSync;
    private int size;
    private int opacity;
    private Position position;

    private int left;
    private int top;
    private int controlWidth;
    private int previewSize;
    private boolean saveFailed;
    private int saveDelay;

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
        roomNames = settings.roomNames();
        extraInfo = settings.extraInfo();
        automaticSecretSync = settings.automaticSecretSync();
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
        toggle("Room names", left, 20 + ROW * 2, half, roomNames,
            value -> roomNames = value);
        toggle("Extra info", right, 20 + ROW * 2, controlWidth - half - 4, extraInfo,
            value -> extraInfo = value);
        slider(20 + ROW * 3, Settings.MIN_SIZE, Settings.MAX_SIZE, size,
            value -> "Map size: " + value + " px", value -> size = value);
        slider(20 + ROW * 4, 0, 100, opacity, value -> "Background: " + value + "%", value -> opacity = value);
        button("Move on HUD", left, 20 + ROW * 5, controlWidth,
            () -> minecraft.setScreen(new DungeonMapPositionScreen(this, dungeonMap, draft(), value -> {
                position = value;
                save();
            })));
        toggle("Auto-sync dungeon secrets", left, 20 + ROW * 6, controlWidth, automaticSecretSync,
            value -> automaticSecretSync = value);
        button("Clear priority", left, 20 + ROW * 7, half, () -> {
            save();
            minecraft.setScreen(new DungeonClearSettingsScreen(this, config));
        });
        button("Done", right, 20 + ROW * 7, controlWidth - half - 4, this::onClose);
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
            int previewHeight = DungeonMapHud.height(side, draft());
            var bounds = new DungeonMapHud.Bounds(right - previewSize + (previewSize - side) / 2,
                top + 20 + Math.max(0, (previewSize - previewHeight) / 2), side);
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
    public void tick() {
        if (saveDelay > 0 && --saveDelay == 0) {
            save();
        }
    }

    @Override
    public void removed() {
        save();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private Settings draft() {
        return new Settings(enabled, hideInBoss, markers, border, size, opacity, position, roomNames, extraInfo,
            automaticSecretSync, config.settings().clear());
    }

    private void save() {
        saveDelay = 0;
        var settings = draft();
        saveFailed = !settings.equals(config.settings()) && !config.save(settings);
    }

    private void toggle(String label, int x, int y, int width, boolean current, Consumer<Boolean> change) {
        addRenderableWidget(CycleButton.onOffBuilder(current)
            .create(x, top + y, width, 20, Component.literal(label), (button, value) -> {
                change.accept(value);
                save();
            }));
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
                saveDelay = SLIDER_SAVE_DELAY;
            }

            private int selected() {
                return min + (int) Math.round(value * (max - min));
            }
        });
    }
}
