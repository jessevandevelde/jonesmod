package dev.jesse.jonesmod.gui;

import dev.jesse.jonesmod.config.SpotifyConfig;
import dev.jesse.jonesmod.config.WidgetPosition;
import dev.jesse.jonesmod.render.ListeningWidgetRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public final class WidgetPositionScreen extends Screen {
    private static final int GRID_WIDTH = 2 * WidgetPosition.MAX_X + ListeningWidgetRenderer.WIDTH + 16;
    private static final int GRID_HEIGHT = 116;
    private static final int HEAD_SIZE = 28;
    private static final int PANEL_HEIGHT = 186;

    private final Screen parent;
    private final SpotifyConfig config;

    private WidgetPosition position;
    private int gridLeft;
    private int gridTop;
    private boolean dragging;
    private double grabX;
    private double grabY;
    private boolean saveFailed;

    public WidgetPositionScreen(Screen parent, SpotifyConfig config) {
        super(Component.literal("Widget position"));
        this.parent = parent;
        this.config = config;
        this.position = config.widgetPosition();
    }

    @Override
    protected void init() {
        gridLeft = (width - GRID_WIDTH) / 2;
        gridTop = Math.max(4, (height - PANEL_HEIGHT) / 2) + 25;
        int buttonsTop = gridTop + GRID_HEIGHT + 7;
        int buttonWidth = (GRID_WIDTH - 12) / 3;
        addRenderableWidget(Button.builder(Component.literal("Reset"), button -> {
            position = WidgetPosition.DEFAULT;
            saveFailed = false;
        }).bounds(gridLeft, buttonsTop, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"), button -> onClose())
            .bounds(gridLeft + buttonWidth + 6, buttonsTop, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Save"), button -> save())
            .bounds(gridLeft + 2 * (buttonWidth + 6), buttonsTop, buttonWidth, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.centeredText(font, title, width / 2, gridTop - 23, 0xFFFFFFFF);
        String instruction = saveFailed ? "Could not save the widget position." : "Drag the widget on the grid.";
        graphics.centeredText(font, instruction, width / 2, gridTop - 11, saveFailed ? 0xFFFFA4A4 : 0xFFB1B8BB);
        graphics.fill(gridLeft, gridTop, gridLeft + GRID_WIDTH, gridTop + GRID_HEIGHT, 0xFF181C1E);

        int spacing = 2 * WidgetPosition.STEP;
        for (int x = gridLeft; x < gridLeft + GRID_WIDTH; x += spacing) {
            graphics.fill(x, gridTop, x + 1, gridTop + GRID_HEIGHT, 0xFF2B3437);
        }
        for (int y = gridTop; y < gridTop + GRID_HEIGHT; y += spacing) {
            graphics.fill(gridLeft, y, gridLeft + GRID_WIDTH, y + 1, 0xFF2B3437);
        }
        graphics.fill(width / 2, gridTop, width / 2 + 1, gridTop + GRID_HEIGHT, 0xFF536660);

        if (minecraft.player != null) {
            PlayerFaceExtractor.extractRenderState(graphics, minecraft.player.getSkin(),
                (width - HEAD_SIZE) / 2, gridTop + 88, HEAD_SIZE);
        }
        int x = baseX() + position.x();
        int y = baseY() + position.y();
        if (dragging || isOverWidget(mouseX, mouseY)) {
            graphics.fill(x - 1, y - 1, x + ListeningWidgetRenderer.WIDTH + 1, y, 0xFF9CD8AC);
            graphics.fill(x - 1, y + ListeningWidgetRenderer.HEIGHT,
                x + ListeningWidgetRenderer.WIDTH + 1, y + ListeningWidgetRenderer.HEIGHT + 1, 0xFF9CD8AC);
        }
        ListeningWidgetRenderer.drawPreview(graphics, font, x, y);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && isOverWidget(event.x(), event.y())) {
            dragging = true;
            grabX = event.x() - position.x();
            grabY = event.y() - position.y();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (dragging && event.button() == 0) {
            position = new WidgetPosition((int) Math.round(event.x() - grabX), (int) Math.round(event.y() - grabY));
            saveFailed = false;
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging && event.button() == 0) {
            dragging = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private int baseX() {
        return gridLeft + (GRID_WIDTH - ListeningWidgetRenderer.WIDTH) / 2;
    }

    private int baseY() {
        return gridTop + 36;
    }

    private boolean isOverWidget(double mouseX, double mouseY) {
        int x = baseX() + position.x();
        int y = baseY() + position.y();
        return mouseX >= x && mouseX < x + ListeningWidgetRenderer.WIDTH
            && mouseY >= y && mouseY < y + ListeningWidgetRenderer.HEIGHT;
    }

    private void save() {
        if (config.setWidgetPosition(position)) {
            onClose();
        } else {
            saveFailed = true;
        }
    }
}
