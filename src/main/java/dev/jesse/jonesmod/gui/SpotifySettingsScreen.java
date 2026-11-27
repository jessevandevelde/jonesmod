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

public final class SpotifySettingsScreen extends Screen {
    private static final int PANEL_HEIGHT = 190;
    private static final int PADDING = 12;
    private static final int BUTTON_HEIGHT = 20;
    private static final int GAP = 6;
    private static final int MUTED = 0xFFB1B8BB;
    private static final int SUCCESS = 0xFF9CD8AC;
    private static final int ERROR = 0xFFFFA4A4;

    private final SpotifyConfig config;
    private final ActivitySync activity;

    private EditBox backend;
    private Button save;
    private Button widget;
    private Button sharing;
    private Button connect;
    private Button check;
    private Button disconnect;
    private String draft;
    private String status = "";
    private int statusColor = MUTED;
    private boolean pending;
    private int left;
    private int top;
    private int panelWidth;

    public SpotifySettingsScreen(SpotifyConfig config, ActivitySync activity) {
        super(Component.literal("jonesmod Spotify"));
        this.config = config;
        this.activity = activity;
        this.draft = config.backendUrl();
    }

    @Override
    protected void init() {
        panelWidth = Math.min(320, width - 16);
        left = (width - panelWidth) / 2;
        top = Math.max(4, (height - PANEL_HEIGHT) / 2);
        int x = left + PADDING;
        int innerWidth = panelWidth - 2 * PADDING;
        int saveWidth = 50;

        backend = new EditBox(font, x, top + 44, innerWidth - saveWidth - GAP, BUTTON_HEIGHT,
            Component.literal("Backend URL"));
        backend.setMaxLength(512);
        backend.setHint(Component.literal("https://music.example.com"));
        backend.setValue(draft);
        backend.setResponder(value -> {
            draft = value;
            updateButtons();
        });
        addRenderableWidget(backend);
        save = addButton("Save", x + innerWidth - saveWidth, top + 44, saveWidth, this::saveBackend);

        int half = (innerWidth - GAP) / 2;
        widget = addButton("", x, top + 75, half, this::toggleWidget);
        sharing = addButton("", x + half + GAP, top + 75, innerWidth - half - GAP, this::toggleSharing);

        int third = (innerWidth - 2 * GAP) / 3;
        connect = addButton("Connect", x, top + 105, third, this::connect);
        check = addButton("Check status", x + third + GAP, top + 105, third, this::checkConnection);
        disconnect = addButton("Disconnect", x + 2 * (third + GAP), top + 105,
            innerWidth - 2 * (third + GAP), this::disconnect);

        addButton("Done", left + (panelWidth - 100) / 2, top + 159, 100, this::onClose);
        updateButtons();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left, top, left + panelWidth, top + PANEL_HEIGHT, 0xF0181C1E);
        graphics.fill(left, top, left + panelWidth, top + 1, 0xFF81958A);
        graphics.text(font, title, left + PADDING, top + 13, 0xFFF5F6F6, false);
        graphics.text(font, "Backend URL", left + PADDING, top + 32, MUTED, false);

        var lines = font.split(Component.literal(status), panelWidth - 2 * PADDING);
        for (int index = 0; index < Math.min(2, lines.size()); index++) {
            graphics.text(font, lines.get(index), left + PADDING, top + 132 + index * 10, statusColor, false);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private Button addButton(String label, int x, int y, int width, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label), button -> action.run())
            .bounds(x, y, width, BUTTON_HEIGHT).build());
    }

    private void updateButtons() {
        boolean dirty = !Objects.equals(draft, config.backendUrl());
        boolean configured = config.backend() != null;
        widget.setMessage(Component.literal(config.enabled() ? "Widgets: On" : "Widgets: Off"));
        sharing.setMessage(Component.literal(config.sharing() ? "Sharing: On" : "Sharing: Off"));
        sharing.active = config.sharing() || (configured && config.enabled());
        backend.active = !pending;
        save.active = dirty && !pending;
        connect.active = configured && !dirty && !pending;
        check.active = connect.active;
        disconnect.active = connect.active;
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
}
