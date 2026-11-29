package dev.jesse.jonesmod.gui;

import dev.jesse.jonesmod.config.DungeonMapConfig;
import dev.jesse.jonesmod.config.DungeonMapConfig.ClearDisplay;
import dev.jesse.jonesmod.config.DungeonMapConfig.Settings;
import dev.jesse.jonesmod.dungeon.DungeonMapHud;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class DungeonClearSettingsScreen extends Screen {
    private static final String[] LABELS = {"Split predictions", "M7 party priority", "Predicted splits",
        "Teammate coverage", "Urgent puzzles", "Recommended routes", "Objective info", "Confidence", "Debug",
        "Save anonymized layouts", "Solo testing"};
    private static final int PANEL_HEIGHT = 196;
    private static final int BUTTON_ROW = 20 + ((LABELS.length + 1) / 2) * 22 + 2;
    private final Screen parent;
    private final DungeonMapConfig config;
    private final boolean[] values;
    private boolean saveFailed;
    private boolean preview;

    DungeonClearSettingsScreen(Screen parent, DungeonMapConfig config) {
        super(Component.literal("Dungeon clear priority"));
        this.parent = parent;
        this.config = config;
        var options = config.settings().clear();
        values = new boolean[]{options.splitPredictions(), options.enabled(), options.predicted(), options.teammates(),
            options.urgent(), options.routes(), options.objective(), options.confidence(), options.debug(),
            options.history(), options.soloTesting()};
    }

    @Override
    protected void init() {
        if (preview) {
            addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
                .bounds(width / 2 - 60, height - 28, 120, 20).build());
            return;
        }
        int size = Math.min(155, (width - 16) / 2 - 3);
        int top = (height - PANEL_HEIGHT) / 2;
        for (int index = 0; index < LABELS.length; index++) {
            int option = index;
            int x = width / 2 + (index % 2 == 0 ? -size - 3 : 3);
            int y = top + 20 + index / 2 * 22;
            addRenderableWidget(CycleButton.onOffBuilder(values[index]).create(x, y, size, 20,
                Component.literal(LABELS[index]), (button, value) -> {
                    values[option] = value;
                    save();
                }));
        }
        addRenderableWidget(Button.builder(Component.literal("Preview selected split"), button -> {
            preview = true;
            rebuildWidgets();
        }).bounds(width / 2 - size - 3, top + BUTTON_ROW, size, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
            .bounds(width / 2 + 3, top + BUTTON_ROW, size, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (preview) {
            int size = Math.min(192, Math.min(width - 16, (height - 56) * 128 / 150));
            graphics.centeredText(font, Component.literal("Selected split preview"), width / 2, 8, 0xFF9ED9E4);
            DungeonMapHud.drawSplitPreview(graphics, new DungeonMapHud.Bounds((width - size) / 2, 22, size),
                config.settings());
            super.extractRenderState(graphics, mouseX, mouseY, partialTick);
            return;
        }
        int top = (height - PANEL_HEIGHT) / 2;
        graphics.centeredText(font, title, width / 2, top + 2, 0xFF9ED9E4);
        if (saveFailed) {
            graphics.centeredText(font, Component.literal("Could not save clear priority settings."),
                width / 2, top + BUTTON_ROW + 24, 0xFFFFA4A4);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void save() {
        var display = new ClearDisplay(values[0], values[1], values[2], values[3], values[4], values[5], values[6],
            values[7], values[8], values[9], values[10]);
        var old = config.settings();
        saveFailed = !config.save(new Settings(old.enabled(), old.hideInBoss(), old.markers(), old.border(), old.size(),
            old.opacity(), old.position(), old.roomNames(), old.extraInfo(), old.automaticSecretSync(), display));
    }

    @Override
    public void onClose() {
        if (preview) {
            preview = false;
            rebuildWidgets();
            return;
        }
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
