package dev.jesse.jonesmod.dungeon;

import com.google.gson.JsonObject;
import dev.jesse.jonesmod.activity.ActivitySync;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.slf4j.LoggerFactory;

import java.util.HexFormat;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class DungeonSplitOverlay {
    private static final long SAMPLE_INTERVAL = TimeUnit.MILLISECONDS.toNanos(250);
    private static final long REQUEST_INTERVAL = TimeUnit.SECONDS.toNanos(2);
    private static final long RETRY_INTERVAL = TimeUnit.SECONDS.toNanos(30);
    private static final int ENTRANCE_COLOR = 30;
    private static final int BLOOD_DOOR_COLOR = 18;
    private static final int WITHER_DOOR_COLOR = 119;
    private static final int GRID_SIZE = 6;
    private static final int EDGE_COUNT = 60;
    private static final int SPLIT_COLOR = 0xFF42C8FF;
    private static final int POSSIBLE_SPLIT_COLOR = 0xFF8FDBFF;
    private static final int SPECIAL_COLOR = 0xFFF4CA78;
    private static final HexFormat HEX = HexFormat.of();

    private MapItemSavedData map;
    private DungeonMapProjection projection;
    private String endpoint;
    private Snapshot snapshot;
    private Snapshot requested;
    private long nextSample;
    private long nextRequest;
    private long splits;
    private long possibleSplits;
    private long specials;
    private int generation;
    private boolean reportedFailure;
    private String requestStatus = "waiting for useful observations";

    void reset() {
        if (map == null) {
            return;
        }
        map = null;
        projection = null;
        snapshot = null;
        requested = null;
        splits = 0;
        possibleSplits = 0;
        specials = 0;
        nextSample = 0;
        nextRequest = 0;
        requestStatus = "waiting for useful observations";
        generation++;
    }

    void tick(Minecraft client, ActivitySync backend, String endpoint, MapItemSavedData data,
              DungeonMapProjection projection) {
        if (data == null || projection == null) {
            reset();
            return;
        }
        if (map != data || !projection.equals(this.projection) || !endpoint.equals(this.endpoint)) {
            reset();
            map = data;
            this.projection = projection;
            this.endpoint = endpoint;
        }

        long now = System.nanoTime();
        if (now >= nextSample) {
            nextSample = now + SAMPLE_INTERVAL;
            snapshot = read(data.colors, projection);
            long candidates = snapshot.unexplored() & ~snapshot.blood();
            splits &= candidates;
            possibleSplits &= candidates;
            specials &= candidates;
        }
        if (snapshot == null || snapshot.revealed() == 0 || (snapshot.unexplored() & ~snapshot.blood()) == 0
            || now < nextRequest || Objects.equals(snapshot, requested)) {
            return;
        }

        var sent = snapshot;
        int requestGeneration = generation;
        if (backend.predictDungeonSplits(client, payload(sent), result -> {
            if (generation == requestGeneration && sent.equals(snapshot)) {
                readMarkers(result, sent.unexplored() & ~sent.blood());
                requestStatus = "backend replied with " + (Long.bitCount(splits) + Long.bitCount(possibleSplits))
                    + " split and " + Long.bitCount(specials) + " special-room predictions";
                reportedFailure = false;
            } else if (generation == requestGeneration) {
                requestStatus = "map changed while waiting for the backend";
            }
        }, error -> {
            if (generation == requestGeneration) {
                requested = null;
                nextRequest = System.nanoTime() + RETRY_INTERVAL;
                requestStatus = error;
                if (!reportedFailure) {
                    LoggerFactory.getLogger("jonesmod").warn("Dungeon predictions: {}", error);
                    reportedFailure = true;
                }
            }
        })) {
            requested = sent;
            nextRequest = now + REQUEST_INTERVAL;
            requestStatus = "request in flight";
        } else {
            requestStatus = "waiting for the backend connection";
        }
    }

    String status() {
        if (snapshot == null) {
            return "Waiting for dungeon map data or alignment.";
        }
        return "Map captured " + Long.bitCount(snapshot.revealed()) + " revealed tiles, "
            + Long.bitCount(snapshot.unexplored()) + " unknown rooms, and "
            + Long.bitCount(snapshot.doors()) + " doorways. " + requestStatus + ".";
    }

    static int test(Minecraft client, ActivitySync backend, Consumer<String> feedback) {
        var example = new Snapshot(4, 0xc20821e5fL, 0x102400L, 0x10120L, 0, 0);
        if (!backend.predictDungeonSplits(client, payload(example), result -> {
            var branches = result.getAsJsonArray("splits");
            var deadEnds = result.getAsJsonArray("specials");
            if (branches == null || deadEnds == null) {
                feedback.accept("The backend is running an older prediction API.");
            } else if (branches.size() == 2 && deadEnds.size() == 1) {
                feedback.accept("Prediction test passed. The backend returned 2 split candidates and 1 special room.");
            } else {
                feedback.accept("The backend replied, but the test expected 2 splits and 1 special room.");
            }
        }, feedback)) {
            feedback.accept("The backend is busy or backing off after a connection failure. Try again shortly.");
            return 0;
        }
        feedback.accept("Sent a test layout to the prediction backend.");
        return 1;
    }

    static JsonObject payload(Snapshot snapshot) {
        var body = new JsonObject();
        if (snapshot.entrance() >= 0) {
            body.addProperty("entrance", snapshot.entrance());
        }
        body.addProperty("revealed", HEX.toHexDigits(snapshot.revealed(), 9));
        body.addProperty("unexplored", HEX.toHexDigits(snapshot.unexplored(), 9));
        body.addProperty("doors", HEX.toHexDigits(snapshot.doors(), 15));
        body.addProperty("blood", HEX.toHexDigits(snapshot.blood(), 9));
        return body;
    }

    static Snapshot read(byte[] colors, DungeonMapProjection projection) {
        int spacing = spacing(projection);
        int half = (spacing - 4) / 2;
        long revealed = 0;
        long unexplored = 0;
        int entrance = -1;
        for (int row = 0; row < GRID_SIZE; row++) {
            for (int column = 0; column < GRID_SIZE; column++) {
                int x = projection.originX() + column * spacing;
                int z = projection.originZ() + row * spacing;
                int cell = row * GRID_SIZE + column;
                int base = pixel(colors, x, z);
                if (DungeonRoomLabels.revealed(colors, x, z, half)) {
                    revealed |= 1L << cell;
                    if (base == ENTRANCE_COLOR) {
                        entrance = cell;
                    }
                } else if (base == 85 || base == 119) {
                    unexplored |= 1L << cell;
                }
            }
        }

        long doors = 0;
        long witherDoors = 0;
        long blood = 0;
        for (int edge = 0; edge < EDGE_COUNT; edge++) {
            int row = edge / 11;
            int offset = edge % 11;
            boolean east = offset < 5;
            int cell = row * GRID_SIZE + (east ? offset : offset - 5);
            boolean seenNear = (revealed & (1L << cell)) != 0;
            int far = cell + (east ? 1 : GRID_SIZE);
            boolean seenFar = (revealed & (1L << far)) != 0;
            if ((!seenNear && !seenFar) || !doorAt(colors, projection, spacing, edge)) {
                continue;
            }
            doors |= 1L << edge;
            int color = pixel(colors, doorX(projection, spacing, edge), doorZ(projection, spacing, edge));
            if (color == WITHER_DOOR_COLOR) {
                witherDoors |= 1L << edge;
            }
            if (seenNear != seenFar) {
                long target = 1L << (seenNear ? far : cell);
                unexplored |= target;
                if (color == BLOOD_DOOR_COLOR) {
                    blood |= target;
                }
            }
        }
        return new Snapshot(entrance, revealed, doors, unexplored, blood, witherDoors);
    }

    private static boolean doorAt(byte[] colors, DungeonMapProjection projection, int spacing, int edge) {
        int x = doorX(projection, spacing, edge);
        int z = doorZ(projection, spacing, edge);
        // A door crosses the gap and stays narrower than the room.
        if (pixel(colors, x, z) == 0) {
            return false;
        }
        return edge % 11 < 5
            ? pixel(colors, x - 1, z) != 0 && pixel(colors, x + 1, z) != 0
                && pixel(colors, x, z - 5) == 0 && pixel(colors, x, z + 5) == 0
            : pixel(colors, x, z - 1) != 0 && pixel(colors, x, z + 1) != 0
                && pixel(colors, x - 5, z) == 0 && pixel(colors, x + 5, z) == 0;
    }

    private void readMarkers(JsonObject result, long unexplored) {
        var specialRooms = result.getAsJsonArray("specials");
        if (specialRooms == null) {
            throw new IllegalArgumentException("Backend does not support room predictions.");
        }
        long confirmed = 0;
        long possible = 0;
        long deadEnds = 0;
        for (var split : result.getAsJsonArray("splits")) {
            var marker = split.getAsJsonObject();
            long cell = cellBit(marker.get("cell").getAsInt());
            if ("samples".equals(marker.get("basis").getAsString())) {
                confirmed |= cell;
            } else {
                possible |= cell;
            }
        }
        for (var special : specialRooms) {
            deadEnds |= cellBit(special.getAsInt());
        }
        splits = confirmed & unexplored;
        possibleSplits = possible & unexplored;
        specials = deadEnds & unexplored;
    }

    private static long cellBit(int cell) {
        return cell >= 0 && cell < GRID_SIZE * GRID_SIZE ? 1L << cell : 0;
    }

    void draw(GuiGraphicsExtractor graphics) {
        drawCells(graphics, splits, "Split", SPLIT_COLOR);
        drawCells(graphics, possibleSplits, "Split?", POSSIBLE_SPLIT_COLOR);
        drawCells(graphics, specials, "Spec?", SPECIAL_COLOR);
    }

    private void drawCells(GuiGraphicsExtractor graphics, long cells, String text, int color) {
        for (; cells != 0; cells &= cells - 1) {
            int cell = Long.numberOfTrailingZeros(cells);
            int spacing = spacing(projection);
            int half = (spacing - 4) / 2;
            int x = projection.originX() + cell % GRID_SIZE * spacing + half;
            int z = projection.originZ() + cell / GRID_SIZE * spacing + half;
            var font = Minecraft.getInstance().font;
            int width = font.width(text);
            float scale = Math.min(0.6f, (half * 2 - 2) / (float) (width + 1));
            graphics.fill(x - half + 1, z - 4, x + half, z + 4, 0xFF202831);
            var pose = graphics.pose();
            pose.pushMatrix();
            pose.translate(x - width * scale / 2, z - font.lineHeight * scale / 2);
            pose.scale(scale);
            graphics.text(font, text, 0, 0, color, true);
            pose.popMatrix();
        }
    }

    private static int spacing(DungeonMapProjection projection) {
        return Math.round(projection.pixelsPerBlock() * 32);
    }

    private static int doorX(DungeonMapProjection projection, int spacing, int edge) {
        int offset = edge % 11;
        return projection.originX() + (offset < 5 ? (offset + 1) * spacing - 2
            : (offset - 5) * spacing + (spacing - 4) / 2);
    }

    private static int doorZ(DungeonMapProjection projection, int spacing, int edge) {
        int row = edge / 11;
        return projection.originZ() + (edge % 11 < 5 ? row * spacing + (spacing - 4) / 2
            : (row + 1) * spacing - 2);
    }

    private static int pixel(byte[] colors, int x, int z) {
        return x >= 0 && z >= 0 && x < 128 && z < 128 ? Byte.toUnsignedInt(colors[z * 128 + x]) : 0;
    }

    record Snapshot(int entrance, long revealed, long doors, long unexplored, long blood, long witherDoors) {}
}
