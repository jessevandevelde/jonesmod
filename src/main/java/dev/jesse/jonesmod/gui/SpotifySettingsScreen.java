package dev.jesse.jonesmod.gui;

import dev.jesse.jonesmod.activity.ActivitySync;
import dev.jesse.jonesmod.config.SpotifyConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.util.Objects;
import java.util.function.Function;

public final class SpotifySettingsScreen extends Screen {
    private static final int PANEL_HEIGHT = 204;
    private static final int HEADER_HEIGHT = 24;
    private static final int GAP = 6;
    private static final int PANEL = 0xFF11141A;
    private static final int RAIL = 0xFF181D25;
    private static final int BORDER = 0xFF343E4B;
    private static final int ACCENT = 0xFF9ED9E4;
    private static final int TEXT = 0xFFF1F5F8;
    private static final int MUTED = 0xFFABB6C2;
    private static final int SUCCESS = 0xFF9CD8AC;
    private static final int ERROR = 0xFFFFA4A4;

    private enum Page {
        GENERAL, CONNECTION
    }

    private enum ButtonStyle {
        ACTION, NAVIGATION, TOGGLE
    }

    private final SpotifyConfig config;
    private final ActivitySync activity;
    private final Function<Screen, Screen> mapSettings;

    private EditBox backend;
    private Button save;
    private SettingsButton widget;
    private SettingsButton sharing;
    private Button connect;
    private Button check;
    private Button disconnect;
    private Button positionEditor;
    private SettingsButton generalPage;
    private SettingsButton connectionPage;
    private Page page = Page.GENERAL;
    private String draft;
    private String status = "";
    private int statusColor = MUTED;
    private boolean pending;
    private int left;
    private int top;
    private int panelWidth;
    private int railWidth;
    private int contentLeft;
    private int contentRight;

    public SpotifySettingsScreen(SpotifyConfig config, ActivitySync activity, Function<Screen, Screen> mapSettings) {
        super(Component.literal("jonesmod Settings"));
        this.config = config;
        this.activity = activity;
        this.mapSettings = mapSettings;
        this.draft = config.backendUrl();
    }

    @Override
    protected void init() {
        panelWidth = Math.min(530, width - 16);
        left = (width - panelWidth) / 2;
        top = Math.max(2, (height - PANEL_HEIGHT) / 2);
        railWidth = Math.min(100, Math.max(68, panelWidth / 4));
        contentLeft = left + railWidth + 12;
        contentRight = left + panelWidth - 12;
        int innerWidth = contentRight - contentLeft;

        generalPage = addButton("General", left + 6, top + 31, railWidth - 12, ButtonStyle.NAVIGATION,
            () -> selectPage(Page.GENERAL));
        connectionPage = addButton("Connection", left + 6, top + 53, railWidth - 12, ButtonStyle.NAVIGATION,
            () -> selectPage(Page.CONNECTION));
        addButton("Dungeon map", left + 6, top + 75, railWidth - 12, ButtonStyle.NAVIGATION,
            () -> minecraft.setScreen(mapSettings.apply(this)));
        addButton("Close", contentRight - 46, top + 3, 46, ButtonStyle.ACTION, this::onClose);

        backend = new EditBox(font, contentLeft, top + 81, innerWidth - 44 - GAP, 18,
            Component.literal("Backend URL"));
        backend.setMaxLength(512);
        backend.setHint(Component.literal("https://music.example.com"));
        backend.setValue(draft);
        backend.setResponder(value -> {
            draft = value;
            updateButtons();
        });
        addRenderableWidget(backend);
        save = addButton("Save", contentRight - 44, top + 81, 44, ButtonStyle.ACTION, this::saveBackend);

        widget = addButton("Show widgets", contentRight - 38, top + 73, 38, ButtonStyle.TOGGLE, this::toggleWidget);
        sharing = addButton("Share listening", contentRight - 38, top + 102, 38, ButtonStyle.TOGGLE, this::toggleSharing);
        positionEditor = addButton("Move widget", contentRight - 72, top + 131, 72, ButtonStyle.ACTION,
            () -> minecraft.setScreen(new WidgetPositionScreen(this, config)));

        int third = (innerWidth - 2 * GAP) / 3;
        connect = addButton("Connect", contentLeft, top + 130, third, ButtonStyle.ACTION, this::connect);
        check = addButton("Check status", contentLeft + third + GAP, top + 130, third,
            ButtonStyle.ACTION, this::checkConnection);
        disconnect = addButton("Disconnect", contentLeft + 2 * (third + GAP), top + 130,
            innerWidth - 2 * (third + GAP), ButtonStyle.ACTION, this::disconnect);
        updateButtons();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int right = left + panelWidth;
        int bottom = top + PANEL_HEIGHT;
        graphics.fill(left - 1, top - 1, right + 1, bottom + 1, BORDER);
        graphics.fill(left, top, right, bottom, PANEL);
        graphics.fill(left, top, right, top + HEADER_HEIGHT, RAIL);
        graphics.fill(left, top + HEADER_HEIGHT, left + railWidth, bottom, RAIL);
        graphics.fill(left, top + HEADER_HEIGHT - 1, right, top + HEADER_HEIGHT, BORDER);
        graphics.fill(left + railWidth - 1, top + HEADER_HEIGHT, left + railWidth, bottom, BORDER);
        graphics.text(font, title, left + 10, top + 8, ACCENT, false);
        graphics.text(font, page == Page.GENERAL ? "General" : "Connection", contentLeft, top + 33, TEXT, false);

        if (page == Page.GENERAL) {
            section(graphics, "Widget and sharing", 54);
            setting(graphics, "Show widgets", "Display songs above players.", 73, 44);
            setting(graphics, "Share listening", "Let nearby players see your current song.", 102, 44);
            setting(graphics, "Widget position", "Adjust the offset above players.", 131, 78);
        } else {
            section(graphics, "Backend", 54);
            graphics.text(font, "Backend URL", contentLeft, top + 68, MUTED, false);
            section(graphics, "Spotify account", 113);
        }

        var lines = font.split(Component.literal(status), contentRight - contentLeft);
        for (int index = 0; index < Math.min(2, lines.size()); index++) {
            graphics.text(font, lines.get(index), contentLeft, top + 165 + index * 10, statusColor, false);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void section(GuiGraphicsExtractor graphics, String label, int offset) {
        int y = top + offset;
        graphics.text(font, label, contentLeft, y, ACCENT, false);
        graphics.fill(contentLeft, y + 10, contentRight, y + 11, BORDER);
    }

    private void setting(GuiGraphicsExtractor graphics, String label, String description, int offset, int reserved) {
        int y = top + offset;
        graphics.text(font, label, contentLeft, y, TEXT, false);
        String line = font.plainSubstrByWidth(description, contentRight - contentLeft - reserved);
        graphics.text(font, line, contentLeft, y + 11, MUTED, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private SettingsButton addButton(String label, int x, int y, int width, ButtonStyle style, Runnable action) {
        return addRenderableWidget(new SettingsButton(label, x, y, width, style, action));
    }

    private void selectPage(Page selected) {
        if (page != selected) {
            page = selected;
            clearFocus();
            updateButtons();
        }
    }

    private void updateButtons() {
        boolean dirty = !Objects.equals(draft, config.backendUrl());
        boolean configured = config.backend() != null;
        boolean general = page == Page.GENERAL;
        generalPage.highlighted = general;
        connectionPage.highlighted = !general;
        widget.setToggle("Show widgets", config.enabled());
        sharing.setToggle("Share listening", config.sharing());
        widget.visible = general;
        sharing.visible = general;
        positionEditor.visible = general;
        backend.visible = !general;
        save.visible = !general;
        connect.visible = !general;
        check.visible = !general;
        disconnect.visible = !general;
        sharing.active = config.sharing() || (configured && config.enabled());
        backend.active = !pending;
        save.active = dirty && !pending;
        connect.active = configured && !dirty && !pending;
        check.active = connect.active;
        disconnect.active = connect.active;
        positionEditor.active = !pending;
    }

    private void saveBackend() {
        URI url = SpotifyConfig.parseBackend(draft);
        if (url == null && !draft.isBlank()) {
            showStatus("Use HTTPS or http://127.0.0.1 for local testing.", ERROR);
            return;
        }
        String error = activity.changeBackend(url);
        if (error != null) {
            showStatus(error, ERROR);
            return;
        }
        backend.setValue(config.backendUrl());
        showStatus(url == null ? "Backend address cleared." : "Backend saved. Connect to share your music.", SUCCESS);
    }

    private void toggleWidget() {
        boolean enabled = !config.enabled();
        boolean saved = config.setEnabled(enabled);
        activity.refresh();
        showSetting(saved, enabled ? "Widgets enabled." : "Widgets hidden and sharing paused.");
    }

    private void toggleSharing() {
        boolean sharingEnabled = !config.sharing();
        boolean saved = config.setSharing(sharingEnabled);
        activity.refresh();
        showSetting(saved, sharingEnabled ? "Sharing enabled. Connect your account if needed." : "Sharing turned off.");
    }

    private void showSetting(boolean saved, String message) {
        showStatus(saved ? message : "Changed for this session. Could not save the setting.", saved ? SUCCESS : ERROR);
    }

    private void connect() {
        pending = true;
        showStatus("Requesting the Spotify sign-in link...", MUTED);
        activity.connect(minecraft, url -> {
            finish("After approving Spotify in your browser, select Check status.", MUTED);
            if (minecraft.screen == this) {
                ConfirmLinkScreen.confirmLinkNow(this, url);
            }
        }, this::fail);
    }

    private void checkConnection() {
        pending = true;
        showStatus("Checking your account link...", MUTED);
        activity.checkConnection(minecraft,
            linked -> finish(linked ? "Spotify account linked." : "Spotify account is not linked.",
                linked ? SUCCESS : MUTED),
            this::fail);
    }

    private void disconnect() {
        pending = true;
        showStatus("Disconnecting your Spotify account...", MUTED);
        activity.disconnect(minecraft, () -> finish("Spotify account disconnected.", SUCCESS), this::fail);
    }

    private void fail(String message) {
        finish(message, ERROR);
    }

    private void finish(String message, int color) {
        pending = false;
        showStatus(message, color);
    }

    private void showStatus(String message, int color) {
        status = message;
        statusColor = color;
        updateButtons();
    }

    private final class SettingsButton extends Button {
        private final ButtonStyle style;
        private boolean highlighted;

        private SettingsButton(String label, int x, int y, int width, ButtonStyle style, Runnable action) {
            super(x, y, width, 18, Component.literal(label), button -> action.run(), DEFAULT_NARRATION);
            this.style = style;
        }

        private void setToggle(String label, boolean value) {
            highlighted = value;
            setMessage(Component.literal(label + (value ? ": On" : ": Off")));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int right = x + getWidth();
            int bottom = y + getHeight();
            boolean focused = active && isHoveredOrFocused();
            if (style == ButtonStyle.NAVIGATION) {
                if (highlighted || focused) {
                    graphics.fill(x, y, right, bottom, highlighted ? 0xFF284354 : 0xFF283442);
                }
                if (highlighted) {
                    graphics.fill(x, y + 2, x + 2, bottom - 2, ACCENT);
                }
                graphics.text(font, getMessage(), x + 7, y + 5, highlighted || focused ? TEXT : MUTED, false);
                return;
            }
            graphics.fill(x, y, right, bottom, focused ? ACCENT : BORDER);
            graphics.fill(x + 1, y + 1, right - 1, bottom - 1,
                highlighted && active ? 0xFF285573 : focused ? 0xFF334356 : RAIL);
            Component label = style == ButtonStyle.TOGGLE ? Component.literal(highlighted ? "On" : "Off") : getMessage();
            String text = font.plainSubstrByWidth(label.getString(), getWidth() - 6);
            graphics.centeredText(font, text, x + getWidth() / 2, y + 5, active ? TEXT : MUTED);
        }
    }
}
