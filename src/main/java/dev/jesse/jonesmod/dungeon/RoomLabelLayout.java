package dev.jesse.jonesmod.dungeon;

import java.util.function.Predicate;
import java.util.function.ToIntFunction;

final class RoomLabelLayout {
    private static final float PADDING = 1.5f;
    private static final float MAX_SCALE = 1.25f;

    private RoomLabelLayout() {
    }

    static Area area(long cells, int gridSize, int originX, int originZ, int spacing, int tileSize,
                     Predicate<Area> insideRoom) {
        Area best = null;
        for (int cell = 0; cell < gridSize * gridSize; cell++) {
            if ((cells & (1L << cell)) == 0) {
                continue;
            }
            int x = cell % gridSize;
            int z = cell / gridSize;
            for (int width = 1; x + width <= gridSize; width++) {
                long row = ((1L << width) - 1) << cell;
                for (int depth = 1; z + depth <= gridSize; depth++, row <<= gridSize) {
                    if ((cells & row) != row) {
                        break;
                    }
                    int spanX = (width - 1) * spacing + tileSize;
                    int spanZ = (depth - 1) * spacing + tileSize;
                    if (best == null || spanX * spanZ > best.width * best.height
                        || (spanX * spanZ == best.width * best.height && spanX > best.width)) {
                        var candidate = new Area(originX + x * spacing + spanX / 2f, originZ + z * spacing + spanZ / 2f,
                            spanX, spanZ);
                        if (insideRoom.test(candidate)) {
                            best = candidate;
                        }
                    }
                }
            }
        }
        if (best != null) {
            return best;
        }
        // Some rooms have a secondary outline inside the tile. Try smaller boxes centered on a tile.
        for (int inset = 1; inset <= 3; inset++) {
            int span = tileSize - 2 * inset;
            for (int cell = 0; cell < gridSize * gridSize; cell++) {
                if ((cells & (1L << cell)) != 0) {
                    var candidate = new Area(originX + (cell % gridSize) * spacing + tileSize / 2f,
                        originZ + (cell / gridSize) * spacing + tileSize / 2f, span, span);
                    if (insideRoom.test(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    static Text fit(String name, String progress, Area area, int lineHeight, ToIntFunction<String> measure) {
        int progressWidth = progress == null ? 0 : measure.applyAsInt(progress);
        int progressHeight = progress == null ? 0 : lineHeight;
        if (name == null) {
            int height = 7 + progressHeight;
            return new Text(null, null, 0, 0, progress, progressWidth, height,
                scale(area, Math.max(8, progressWidth), height));
        }
        int width = measure.applyAsInt(name);
        int singleHeight = lineHeight + progressHeight;
        var best = new Text(name, null, width, 0, progress, progressWidth, singleHeight,
            scale(area, Math.max(width, progressWidth), singleHeight));
        for (int split = name.indexOf(' '); split >= 0; split = name.indexOf(' ', split + 1)) {
            String first = name.substring(0, split).strip();
            String second = name.substring(split + 1).strip();
            if (first.isEmpty() || second.isEmpty()) {
                continue;
            }
            int firstWidth = measure.applyAsInt(first);
            int secondWidth = measure.applyAsInt(second);
            int height = lineHeight * 2 + progressHeight;
            float scale = scale(area, Math.max(progressWidth, Math.max(firstWidth, secondWidth)), height);
            if (scale > best.scale) {
                best = new Text(first, second, firstWidth, secondWidth, progress, progressWidth, height, scale);
            }
        }
        return best;
    }

    private static float scale(Area area, int width, int height) {
        return Math.min(MAX_SCALE, Math.min((area.width - 2f * PADDING) / (width + 2),
            (area.height - 2f * PADDING) / (height + 2)));
    }

    record Area(float x, float z, int width, int height) {
        int left() { return (int) (x - width / 2f); }
        int top() { return (int) (z - height / 2f); }
    }

    record Text(String first, String second, int firstWidth, int secondWidth, String progress, int progressWidth,
                int height, float scale) {}
}
