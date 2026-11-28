package dev.jesse.jonesmod.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.jesse.jonesmod.activity.Track;
import dev.jesse.jonesmod.config.SpotifyConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

public final class ListeningWidgetRenderer {
    public static final int WIDTH = 96;
    public static final int HEIGHT = 24;
    private static final int PADDING = 3;
    private static final int COVER = 18;
    private static final int GAP = 4;
    private static final int TEXT_WIDTH = WIDTH - 2 * PADDING - COVER - GAP;
    private static final int BACKGROUND = 0xD9000000;
    private static final int TITLE = 0xFFFFFFFF;
    private static final int ARTIST = 0xFFAAAAAA;
    private static final int FULL_LIGHT = 0x00F000F0;

    private final ArtworkCache artwork = new ArtworkCache();
    private final SpotifyConfig config;

    public ListeningWidgetRenderer(SpotifyConfig config) {
        this.config = config;
    }

    public void submit(Minecraft client, Track track, Vec3 attachment, PoseStack pose,
            SubmitNodeCollector collector, CameraRenderState camera) {
        var position = config.widgetPosition();
        pose.pushPose();
        pose.translate(attachment.x, attachment.y + 0.5, attachment.z);
        pose.mulPose(camera.orientation);
        pose.scale(0.025f, -0.025f, 0.025f);
        pose.translate(0, -3, 0);
        pose.scale(0.68f, 0.68f, 0.68f);
        pose.translate(-WIDTH / 2.0 + position.x(), -1.5 * HEIGHT + position.y(), 0);

        collector.order(0).submitCustomGeometry(pose, RenderTypes.debugQuads(), (matrix, buffer) -> {
            rectangle(matrix, buffer, 0, 2, WIDTH, HEIGHT - 2, 0, BACKGROUND);
            rectangle(matrix, buffer, 1, 1, WIDTH - 1, 2, 0, BACKGROUND);
            rectangle(matrix, buffer, 2, 0, WIDTH - 2, 1, 0, BACKGROUND);
            rectangle(matrix, buffer, 1, HEIGHT - 2, WIDTH - 1, HEIGHT - 1, 0, BACKGROUND);
            rectangle(matrix, buffer, 2, HEIGHT - 1, WIDTH - 2, HEIGHT, 0, BACKGROUND);
        });

        var texture = artwork.get(client, track.artwork());
        if (texture == null) {
            collector.order(1).submitCustomGeometry(pose, RenderTypes.debugQuads(),
                    (matrix, buffer) -> rectangle(matrix, buffer, PADDING, PADDING, PADDING + COVER, PADDING + COVER,
                            0.1f, 0xFF242424));
        } else {
            collector.order(1).submitCustomGeometry(pose, RenderTypes.text(texture), (matrix, buffer) -> {
                float end = PADDING + COVER;
                coverVertex(matrix, buffer, PADDING, PADDING, 0, 0);
                coverVertex(matrix, buffer, PADDING, end, 0, 1);
                coverVertex(matrix, buffer, end, end, 1, 1);
                coverVertex(matrix, buffer, end, PADDING, 1, 0);
            });
        }

        pose.translate(0, 0, 0.1);
        drawLine(client.font, collector, pose, track.title(), 3, TITLE);
        drawLine(client.font, collector, pose, track.artist(), 13, ARTIST);
        pose.popPose();
    }

    public static void drawPreview(GuiGraphicsExtractor graphics, Font font, int x, int y) {
        graphics.fill(x, y + 2, x + WIDTH, y + HEIGHT - 2, BACKGROUND);
        graphics.fill(x + 1, y + 1, x + WIDTH - 1, y + 2, BACKGROUND);
        graphics.fill(x + 2, y, x + WIDTH - 2, y + 1, BACKGROUND);
        graphics.fill(x + 1, y + HEIGHT - 2, x + WIDTH - 1, y + HEIGHT - 1, BACKGROUND);
        graphics.fill(x + 2, y + HEIGHT - 1, x + WIDTH - 2, y + HEIGHT, BACKGROUND);
        graphics.fill(x + PADDING, y + PADDING, x + PADDING + COVER, y + PADDING + COVER, 0xFF242424);
        int textX = x + PADDING + COVER + GAP;
        graphics.text(font, "Song title", textX, y + 3, TITLE, false);
        graphics.text(font, "Artist", textX, y + 13, ARTIST, false);
    }

    private static void drawLine(Font font, SubmitNodeCollector collector, PoseStack pose, String text, int y,
            int color) {
        String displayed = font.width(text) <= TEXT_WIDTH
                ? text
                : font.plainSubstrByWidth(text, TEXT_WIDTH - font.width("\u2026")) + "\u2026";
        collector.order(2).submitText(pose, PADDING + COVER + GAP, y,
                Component.literal(displayed).getVisualOrderText(), false, Font.DisplayMode.NORMAL,
                FULL_LIGHT, color, 0, 0);
    }

    private static void rectangle(PoseStack.Pose pose, VertexConsumer buffer, float left, float top, float right,
            float bottom, float z, int color) {
        buffer.addVertex(pose, left, top, z).setColor(color);
        buffer.addVertex(pose, left, bottom, z).setColor(color);
        buffer.addVertex(pose, right, bottom, z).setColor(color);
        buffer.addVertex(pose, right, top, z).setColor(color);
    }

    private static void coverVertex(PoseStack.Pose pose, VertexConsumer buffer, float x, float y, float u, float v) {
        buffer.addVertex(pose, x, y, 0.1f).setColor(TITLE).setUv(u, v).setLight(FULL_LIGHT);
    }
}
