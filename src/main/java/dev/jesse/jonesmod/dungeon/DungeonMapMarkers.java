package dev.jesse.jonesmod.dungeon;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.resources.model.sprite.SpriteId;
import net.minecraft.util.Mth;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.util.ArrayList;
import java.util.List;

final class DungeonMapMarkers {
    private static final long DEFAULT_UPDATE_NS = 250_000_000L;
    private static final long MIN_UPDATE_NS = 80_000_000L;
    private static final long MAX_UPDATE_NS = 500_000_000L;
    private static final float ROTATION_STEP = Mth.TWO_PI / 16;
    private static final float SNAP_DISTANCE = 24;

    private final List<Marker> markers = new ArrayList<>();
    private MapItemSavedData map;
    private long lastUpdate;
    private long updateInterval = DEFAULT_UPDATE_NS;
    private long nextCalibration;
    private int floor;
    private DungeonMapProjection projection;
    private boolean localAligned;
    private Marker localMarker;

    void update(MapItemSavedData data) {
        update(data, -1, false, null);
    }

    DungeonMapProjection projection() {
        return projection;
    }

    void update(MapItemSavedData data, int floor, boolean inBoss, LocalPlayer player) {
        if (map != data) {
            map = data;
            markers.clear();
            lastUpdate = 0;
            updateInterval = DEFAULT_UPDATE_NS;
            projection = null;
            localAligned = false;
            nextCalibration = 0;
        }
        if (this.floor != floor) {
            this.floor = floor;
            projection = null;
            localAligned = false;
            nextCalibration = 0;
        }
        localMarker = null;
        if (data == null) {
            return;
        }

        int previousCount = markers.size();
        int index = 0;
        long now = System.nanoTime();
        // Minecraft receives decorations in packet order, without player IDs.
        for (MapDecoration decoration : data.getDecorations()) {
            // A decoration packet rebuilds the list with new objects, even for stationary markers.
            if (index == 0 && (previousCount == 0 || markers.getFirst().decoration != decoration)) {
                updateInterval = estimateInterval(updateInterval, now - lastUpdate);
                lastUpdate = now;
            }
            if (index < previousCount) {
                markers.get(index).update(decoration, now, updateInterval + updateInterval / 5);
            } else {
                markers.add(new Marker(decoration, now, updateInterval));
            }
            if (decoration.type().equals(MapDecorationTypes.FRAME)) {
                localMarker = markers.get(index);
            }
            index++;
        }
        if (index != previousCount) {
            markers.subList(index, markers.size()).clear();
            for (int i = 0; i < index; i++) {
                markers.get(i).snap();
            }
        }
        if (inBoss || player == null || player.isSpectator()) {
            localMarker = null;
            return;
        }
        if (!localAligned && (nextCalibration == 0 || now - nextCalibration >= 0)) {
            nextCalibration = now + DEFAULT_UPDATE_NS;
            var candidate = DungeonMapProjection.calibrate(data.colors, floor);
            if (candidate != null) {
                projection = candidate;
                localAligned = localMarker != null && Math.abs(candidate.x(player.getX()) - localMarker.x) <= 10
                    && Math.abs(candidate.z(player.getZ()) - localMarker.y) <= 10;
            }
        }
    }

    void draw(GuiGraphicsExtractor graphics) {
        if (markers.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        var pose = graphics.pose();
        var client = Minecraft.getInstance();
        float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        var atlas = client.getTextureManager().getTexture(Sheets.MAP_DECORATIONS_SHEET);
        var texture = atlas.getTextureView();
        var sampler = atlas.getSampler();
        for (int i = 0; i < markers.size(); i++) {
            Marker marker = markers.get(i);
            float progress = marker.progress(now);
            float x = Mth.lerp(progress, marker.startX, marker.x);
            float y = Mth.lerp(progress, marker.startY, marker.y);
            float angle = Mth.lerp(progress, marker.startAngle, marker.angle);
            if (marker == localMarker && localAligned && client.player != null) {
                var player = client.player;
                float liveX = projection.x(Mth.lerp(partialTick, player.xOld, player.getX()));
                float liveZ = projection.z(Mth.lerp(partialTick, player.zOld, player.getZ()));
                if (liveX >= 0 && liveX < 128 && liveZ >= 0 && liveZ < 128) {
                    x = liveX;
                    y = liveZ;
                    angle = player.getYRot() * Mth.DEG_TO_RAD;
                }
            }
            pose.pushMatrix();
            pose.translate(x, y).rotate(angle).translate(-0.5f, 0.5f);
            var sprite = graphics.getSprite(marker.sprite);
            // Match the vertical UV order Minecraft uses for held map decorations.
            graphics.blit(texture, sampler, -4, -4, 4, 4,
                sprite.getU0(), sprite.getU1(), sprite.getV1(), sprite.getV0());
            pose.popMatrix();

            var name = marker.decoration.name().orElse(null);
            if (name != null) {
                var font = client.font;
                int width = font.width(name);
                float scale = Math.min(25f / width, 2f / 3f);
                pose.pushMatrix();
                pose.translate(x - width * scale / 2, y + 4).scale(scale);
                graphics.text(font, name, 0, 0, 0xFFFFFFFF, false);
                pose.popMatrix();
            }
        }
    }

    static long estimateInterval(long previous, long elapsed) {
        if (elapsed <= 0 || elapsed > 2 * MAX_UPDATE_NS) {
            return DEFAULT_UPDATE_NS;
        }
        long sample = Math.clamp(elapsed, MIN_UPDATE_NS, MAX_UPDATE_NS);
        return previous + (sample - previous) / 3;
    }

    static float shortestTurn(float from, float to) {
        return from + Mth.wrapDegrees((to - from) * Mth.RAD_TO_DEG) * Mth.DEG_TO_RAD;
    }

    private static final class Marker {
        private MapDecoration decoration;
        private SpriteId sprite;
        private float startX, startY, startAngle;
        private float x, y, angle;
        private long startTime;
        private long duration;

        private Marker(MapDecoration decoration, long now, long interval) {
            duration = interval;
            update(decoration, now, interval);
        }

        private void update(MapDecoration next, long now, long interval) {
            if (next == decoration) {
                return;
            }

            float nextX = 64 + next.x() / 2f;
            float nextY = 64 + next.y() / 2f;
            float nextAngle = (next.rot() & 15) * ROTATION_STEP;
            boolean sameMarker = decoration != null && decoration.type().equals(next.type())
                && decoration.name().equals(next.name());
            var previous = decoration;
            decoration = next;
            if (sprite == null || !sprite.texture().equals(next.getSpriteLocation())) {
                // SpriteId takes the atlas texture, not the atlas definition ID.
                sprite = new SpriteId(Sheets.MAP_DECORATIONS_SHEET, next.getSpriteLocation());
            }
            if (sameMarker && previous.x() == next.x() && previous.y() == next.y() && previous.rot() == next.rot()) {
                return;
            }

            float progress = progress(now);
            startX = Mth.lerp(progress, startX, x);
            startY = Mth.lerp(progress, startY, y);
            startAngle = Mth.lerp(progress, startAngle, angle) % Mth.TWO_PI;
            float dx = nextX - startX;
            float dy = nextY - startY;
            x = nextX;
            y = nextY;
            angle = shortestTurn(startAngle, nextAngle);
            startTime = now;
            duration = interval;
            if (!sameMarker || !isPlayer(next) || dx * dx + dy * dy > SNAP_DISTANCE * SNAP_DISTANCE) {
                angle = nextAngle;
                snap();
            }
        }

        private void snap() {
            startX = x;
            startY = y;
            startAngle = angle;
        }

        private float progress(long now) {
            return Math.clamp((now - startTime) / (float) duration, 0f, 1f);
        }

        private static boolean isPlayer(MapDecoration decoration) {
            var type = decoration.type();
            return type.equals(MapDecorationTypes.FRAME) || type.equals(MapDecorationTypes.PLAYER)
                || type.equals(MapDecorationTypes.RED_MARKER) || type.equals(MapDecorationTypes.BLUE_MARKER);
        }
    }
}
