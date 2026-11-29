package dev.jesse.jonesmod.dungeon;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

final class DungeonRoomLabels {
    private static final int GRID_SIZE = 6;
    private static final int CELL_COUNT = GRID_SIZE * GRID_SIZE;
    private static final int MAP_SIZE = 128;
    private static final int FIRST_ROOM_CENTER = -185;
    private static final int ROOM_SPACING = 32;
    private static final int SCANS_PER_UPDATE = 4;
    private static final int WHITE_CHECK = 34;
    private static final int GREEN_CHECK = 30;
    private static final int FAILED_MARK = 18;
    static final int UNCLEARED_COLOR = 0xFF45454A;
    static final int CLEARED_COLOR = 0xFFFFFFFF;
    static final int SECRETS_COLOR = 0xFF66FF72;
    private static final Pattern SECRET_COUNT = Pattern.compile(
        "\\bSecrets:\\s*(\\d{1,3})\\s*/\\s*(\\d{1,3})\\b|\\b(\\d{1,3})\\s*/\\s*(\\d{1,3})\\s+Secrets\\b",
        Pattern.CASE_INSENSITIVE);
    private static final Set<String> IGNORED = Set.of("minecraft:chest", "minecraft:trapped_chest",
        "minecraft:piston_head", "minecraft:moving_piston", "minecraft:water", "minecraft:lava",
        "minecraft:fire", "minecraft:soul_fire");

    private final RoomDefinition[] rooms = new RoomDefinition[CELL_COUNT];
    private final SecretCount[] secrets = new SecretCount[CELL_COUNT];
    private final SecretCount[] sharedSecrets = new SecretCount[CELL_COUNT];
    private final long[] secretUpdates = new long[CELL_COUNT];
    private final boolean[] seen = new boolean[CELL_COUNT];
    private final int[] group = new int[CELL_COUNT];
    private final Map<Block, Integer> blockHashes = new IdentityHashMap<>();
    private final List<Label> labels = new ArrayList<>();
    private final List<Mask> masks = new ArrayList<>();
    private Map<Integer, RoomDefinition> roomDefinitions;
    private MapItemSavedData map;
    private int cooldown;
    private int nextScan;
    private long updateNumber;

    void update(ClientLevel level, MapItemSavedData data, DungeonMapProjection projection, boolean inBoss, Font font) {
        if (map != data) {
            reset();
            map = data;
        }
        if (data == null || projection == null || inBoss) {
            labels.clear();
            masks.clear();
            cooldown = 0;
            return;
        }
        if (cooldown-- > 0) {
            return;
        }
        cooldown = 3;
        identifyRevealedRooms(level, data.colors, projection);
        rebuild(data.colors, projection, font.lineHeight, font::width);
    }

    void reset() {
        map = null;
        Arrays.fill(rooms, null);
        Arrays.fill(secrets, null);
        Arrays.fill(sharedSecrets, null);
        Arrays.fill(secretUpdates, 0);
        updateNumber = 0;
        labels.clear();
        masks.clear();
        cooldown = 0;
        nextScan = 0;
    }

    void onActionBar(double worldX, double worldZ, String message) {
        if (map == null) {
            return;
        }
        int x = roomIndex(worldX);
        int z = roomIndex(worldZ);
        if (x < 0 || x >= GRID_SIZE || z < 0 || z >= GRID_SIZE) {
            return;
        }
        var count = parseSecrets(message);
        if (count != null) {
            int cell = z * GRID_SIZE + x;
            if (!count.equals(secrets[cell])) {
                cooldown = 0;
            }
            secrets[cell] = count;
            secretUpdates[cell] = ++updateNumber;
        }
    }

    static SecretCount parseSecrets(String message) {
        var match = SECRET_COUNT.matcher(message);
        if (!match.find()) {
            return null;
        }
        int group = match.group(1) == null ? 3 : 1;
        int found = Integer.parseInt(match.group(group));
        int total = Integer.parseInt(match.group(group + 1));
        return found <= total ? new SecretCount(found, total) : null;
    }

    List<ObservedRoom> observedRooms() {
        var observations = new ArrayList<ObservedRoom>();
        for (int cell = 0; cell < secrets.length; cell++) {
            var count = secrets[cell];
            if (count != null) {
                observations.add(new ObservedRoom(cell, count.found(), count.total()));
            }
        }
        return observations;
    }

    void replaceSharedSecrets(List<ObservedRoom> observations) {
        Arrays.fill(sharedSecrets, null);
        for (var observation : observations) {
            sharedSecrets[observation.cell()] = new SecretCount(observation.found(), observation.total());
        }
        cooldown = 0;
    }

    private void identifyRevealedRooms(ClientLevel level, byte[] colors, DungeonMapProjection projection) {
        int spacing = Math.round(projection.pixelsPerBlock() * ROOM_SPACING);
        int halfRoom = (spacing - 4) / 2;
        int remaining = SCANS_PER_UPDATE;
        for (int visited = 0; visited < CELL_COUNT && remaining > 0; visited++) {
            int cell = nextScan;
            nextScan = (nextScan + 1) % CELL_COUNT;
            int column = cell % GRID_SIZE;
            int row = cell / GRID_SIZE;
            int x = projection.originX() + column * spacing;
            int z = projection.originZ() + row * spacing;
            if (rooms[cell] == null && revealed(colors, x, z, halfRoom)) {
                rooms[cell] = identify(level, FIRST_ROOM_CENTER + column * ROOM_SPACING,
                    FIRST_ROOM_CENTER + row * ROOM_SPACING);
                remaining--;
            }
        }
    }

    static boolean revealed(byte[] colors, int x, int z, int halfRoom) {
        return discovered(pixel(colors, x, z)) && discovered(pixel(colors, x + halfRoom, z + halfRoom));
    }

    private RoomDefinition identify(ClientLevel level, int x, int z) {
        var chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (chunk == null) {
            return null;
        }
        if (roomDefinitions == null) {
            roomDefinitions = loadRoomDefinitions();
        }
        var position = new BlockPos.MutableBlockPos(x, 0, z);
        int hash = 1;
        for (int y = 140; y >= 12; y--) {
            Block block = chunk.getBlockState(position.setY(y)).getBlock();
            hash = 31 * hash + blockHashes.computeIfAbsent(block, DungeonRoomLabels::blockHash);
        }
        return roomDefinitions.get(hash);
    }

    private static int blockHash(Block block) {
        String id = BuiltInRegistries.BLOCK.getKey(block).toString();
        return (IGNORED.contains(id) || id.endsWith("_planks") ? "minecraft:air" : id).hashCode();
    }

    static Map<Integer, RoomDefinition> loadRoomDefinitions() {
        var definitions = new HashMap<Integer, RoomDefinition>();
        try (var input = DungeonRoomLabels.class.getResourceAsStream("/jonesmod-room-cores.tsv")) {
            if (input == null) {
                return Map.of();
            }
            var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] entry = line.split("\t", 3);
                var definition = new RoomDefinition(entry[0], Integer.parseInt(entry[2]));
                for (String core : entry[1].split(",")) {
                    definitions.put(Integer.parseInt(core), definition);
                }
            }
        } catch (IOException | RuntimeException exception) {
            LoggerFactory.getLogger("jonesmod").warn("Could not load dungeon room names.", exception);
            return Map.of();
        }
        return definitions;
    }

    void rebuild(byte[] colors, DungeonMapProjection projection, int lineHeight, ToIntFunction<String> measure) {
        labels.clear();
        masks.clear();
        Arrays.fill(seen, false);
        int spacing = Math.round(projection.pixelsPerBlock() * ROOM_SPACING);
        int halfRoom = (spacing - 4) / 2;
        for (int index = 0; index < CELL_COUNT; index++) {
            if (seen[index]) {
                continue;
            }
            int originX = projection.originX() + index % GRID_SIZE * spacing;
            int originZ = projection.originZ() + index / GRID_SIZE * spacing;
            int base = pixel(colors, originX, originZ);
            if (!discovered(base)) {
                continue;
            }
            int count = 1;
            group[0] = index;
            seen[index] = true;
            RoomDefinition room = null;
            int lastSecretCell = -1;
            long cells = 0;
            int status = 0;
            for (int i = 0; i < count; i++) {
                int cell = group[i];
                int col = cell % GRID_SIZE;
                int row = cell / GRID_SIZE;
                int x = projection.originX() + col * spacing + halfRoom;
                int z = projection.originZ() + row * spacing + halfRoom;
                cells |= 1L << cell;
                if (room == null) {
                    room = rooms[cell];
                }
                if (secrets[cell] != null && (lastSecretCell < 0 || secretUpdates[cell] > secretUpdates[lastSecretCell])) {
                    lastSecretCell = cell;
                }
                int tileStatus = checkStatus(pixel(colors, x, z), base);
                if (tileStatus != 0) {
                    masks.add(new Mask(x, z, MapColor.getColorFromPackedId(base)));
                    status = combineStatus(status, tileStatus);
                }
                if (col > 0 && pixel(colors, x - spacing / 2, z - 5) == base) {
                    count = add(colors, x - halfRoom - spacing, z - halfRoom, base, cell - 1, count);
                }
                if (col < GRID_SIZE - 1 && pixel(colors, x + spacing / 2, z - 5) == base) {
                    count = add(colors, x - halfRoom + spacing, z - halfRoom, base, cell + 1, count);
                }
                if (row > 0 && pixel(colors, x - 5, z - spacing / 2) == base) {
                    count = add(colors, x - halfRoom, z - halfRoom - spacing, base, cell - GRID_SIZE, count);
                }
                if (row < GRID_SIZE - 1 && pixel(colors, x - 5, z + spacing / 2) == base) {
                    count = add(colors, x - halfRoom, z - halfRoom + spacing, base, cell + GRID_SIZE, count);
                }
            }
            var area = RoomLabelLayout.area(cells, GRID_SIZE, projection.originX(), projection.originZ(),
                spacing, halfRoom * 2, candidate -> fitsMap(candidate, colors, base, projection, spacing, halfRoom));
            // Keep checkmarks and counts in the center tile when the full name cannot fit.
            var markerArea = area != null ? area : new RoomLabelLayout.Area(originX + halfRoom, originZ + halfRoom,
                halfRoom * 2 - 4, halfRoom * 2 - 4);
            var secretCount = lastSecretCell < 0 ? null : secrets[lastSecretCell];
            for (int i = 0; i < count; i++) {
                secretCount = mergeSecrets(secretCount, sharedSecrets[group[i]]);
            }
            String progress = progress(room, secretCount, status == GREEN_CHECK);
            var text = room == null || area == null ? null
                : RoomLabelLayout.fit(room.name(), progress, area, lineHeight, measure);
            var markerText = progress == null ? null
                : RoomLabelLayout.fit(null, progress, markerArea, lineHeight, measure);
            labels.add(new Label(cells, base, room, secretCount, markerArea, text, markerText, status));
        }
    }

    String progressAt(double worldX, double worldZ) {
        int x = roomIndex(worldX);
        int z = roomIndex(worldZ);
        if (x < 0 || x >= GRID_SIZE || z < 0 || z >= GRID_SIZE) {
            return null;
        }
        int cell = z * GRID_SIZE + x;
        long bit = 1L << cell;
        for (var label : labels) {
            if ((label.cells & bit) != 0 && label.markerText != null) {
                return label.markerText.progress();
            }
        }
        var count = mergeSecrets(secrets[cell], sharedSecrets[cell]);
        return count == null ? null : count.display(false);
    }

    List<String> roomStatuses() {
        var statuses = new ArrayList<String>();
        long listedCells = 0;
        for (var label : labels) {
            if (label.markerText == null) {
                continue;
            }
            int cell = Long.numberOfTrailingZeros(label.cells);
            String location = gridLocation(cell);
            String room = label.room == null ? "Room " + location : label.room.name() + " (" + location + ")";
            statuses.add(room + " " + label.markerText.progress());
            listedCells |= label.cells;
        }
        for (int cell = 0; cell < CELL_COUNT; cell++) {
            if ((listedCells & (1L << cell)) != 0) {
                continue;
            }
            var count = mergeSecrets(secrets[cell], sharedSecrets[cell]);
            if (count != null) {
                statuses.add("Room " + gridLocation(cell) + " " + count.display(false));
            }
        }
        return statuses;
    }

    static String gridLocation(int cell) {
        char column = (char) ('A' + cell % GRID_SIZE);
        return Character.toString(column) + (cell / GRID_SIZE + 1);
    }

    List<ClearRoom> clearRooms(long revealed) {
        var result = new ArrayList<ClearRoom>();
        for (var label : labels) {
            long cells = label.cells & revealed;
            int group = Long.numberOfTrailingZeros(cells);
            var count = label.secrets;
            boolean complete = label.status == GREEN_CHECK;
            boolean clear = complete || label.status == WHITE_CHECK;
            String type = switch (label.base) {
                case 18 -> "blood";
                case 30 -> "entrance";
                case 62 -> "trap";
                case 66 -> "puzzle";
                case 74, 122 -> "miniboss";
                case 82 -> "fairy";
                default -> "standard";
            };
            Integer total = count != null ? Integer.valueOf(count.total()) :
                label.room == null ? null : Integer.valueOf(label.room.secrets());
            Integer found = count == null ? null : count.found();
            for (; cells != 0; cells &= cells - 1) {
                result.add(new ClearRoom(Long.numberOfTrailingZeros(cells), group,
                    label.room == null ? "" : label.room.name(), type, clear, complete, found, total));
            }
        }
        return result;
    }

    static String progress(RoomDefinition room, SecretCount reported, boolean complete) {
        if (reported != null) {
            return reported.display(complete);
        }
        if (room == null || room.secrets() == 0) {
            return null;
        }
        int total = room.secrets();
        return (complete ? Integer.toString(total) : "?") + "/" + total;
    }

    static SecretCount mergeSecrets(SecretCount current, SecretCount shared) {
        if (current == null || (shared != null && shared.total() == current.total()
            && shared.found() > current.found())) {
            return shared;
        }
        return current;
    }

    private int add(byte[] colors, int x, int z, int base, int cell, int count) {
        if (seen[cell] || pixel(colors, x, z) != base) {
            return count;
        }
        seen[cell] = true;
        group[count] = cell;
        return count + 1;
    }

    static int roomIndex(double position) {
        return (int) Math.floor((position - FIRST_ROOM_CENTER + ROOM_SPACING / 2.0) / ROOM_SPACING);
    }

    static int checkStatus(int center, int base) {
        return discovered(base) && center != base
            && (center == WHITE_CHECK || center == GREEN_CHECK || center == FAILED_MARK) ? center : 0;
    }

    private static boolean discovered(int base) {
        return base != 0 && base != 85 && base != 119;
    }

    private static int combineStatus(int current, int next) {
        if (current == GREEN_CHECK || next == GREEN_CHECK) {
            return GREEN_CHECK;
        }
        return current == WHITE_CHECK || next == WHITE_CHECK ? WHITE_CHECK : next;
    }

    private static int pixel(byte[] colors, int x, int z) {
        return x >= 0 && z >= 0 && x < MAP_SIZE && z < MAP_SIZE ? Byte.toUnsignedInt(colors[z * MAP_SIZE + x]) : 0;
    }

    static boolean fitsMap(RoomLabelLayout.Area area, byte[] colors, int base, DungeonMapProjection projection,
                           int spacing, int halfRoom) {
        int left = area.left();
        int top = area.top();
        // Inspect the fill, including seams between tiles. Center pixels may contain a vanilla checkmark.
        for (int z = 1; z < area.height() - 1; z++) {
            for (int x = 1; x < area.width() - 1; x++) {
                int color = pixel(colors, left + x, top + z);
                if (color != base && (Math.abs(Math.floorMod(left + x - projection.originX(), spacing) - halfRoom) > 5
                    || Math.abs(Math.floorMod(top + z - projection.originZ(), spacing) - halfRoom) > 5
                    || checkStatus(color, base) == 0)) {
                    return false;
                }
            }
        }
        return true;
    }

    void drawMasks(GuiGraphicsExtractor graphics) {
        for (int i = 0; i < masks.size(); i++) {
            var mark = masks.get(i);
            graphics.fill(mark.x - 5, mark.z - 5, mark.x + 5, mark.z + 5, mark.background);
        }
    }

    void draw(GuiGraphicsExtractor graphics, Font font, boolean showNames) {
        for (int i = 0; i < labels.size(); i++) {
            var label = labels.get(i);
            int color = switch (label.status) {
                case GREEN_CHECK -> SECRETS_COLOR;
                case WHITE_CHECK -> CLEARED_COLOR;
                default -> UNCLEARED_COLOR;
            };
            float x = label.area.x();
            float z = label.area.z();
            if (showNames && label.text != null) {
                drawLabel(graphics, font, label.text, label.area, color, label.status);
            } else if (label.markerText != null) {
                drawLabel(graphics, font, label.markerText, label.area, color, label.status);
            } else if (label.status == FAILED_MARK) {
                drawFailed(graphics, x, z);
            } else {
                drawCheck(graphics, x, z, color);
            }
        }
    }

    static void drawLabel(GuiGraphicsExtractor graphics, Font font, RoomLabelLayout.Text text, RoomLabelLayout.Area area,
                          int color, int status) {
        var pose = graphics.pose();
        graphics.enableScissor(area.left() + 1, area.top() + 1, area.left() + area.width() - 1,
            area.top() + area.height() - 1);
        pose.pushMatrix();
        try {
            pose.translate(area.x(), area.z() - (text.height() + 1) * text.scale() / 2).scale(text.scale());
            if (text.first() == null) {
                if (status == FAILED_MARK) {
                    drawFailed(graphics, 0, 3);
                } else {
                    drawCheck(graphics, 0, 3, color);
                }
            } else {
                drawLine(graphics, font, text.first(), text.firstWidth(), 0, color);
                if (text.second() != null) {
                    drawLine(graphics, font, text.second(), text.secondWidth(), font.lineHeight, color);
                }
            }
            if (text.progress() != null) {
                drawLine(graphics, font, text.progress(), text.progressWidth(), text.height() - font.lineHeight,
                    CLEARED_COLOR);
            }
        } finally {
            pose.popMatrix();
            graphics.disableScissor();
        }
    }

    private static void drawLine(GuiGraphicsExtractor graphics, Font font, String line, int width, int y, int color) {
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(-(width + 1) / 2f, y);
        graphics.text(font, line, 0, 0, color, true);
        pose.popMatrix();
    }

    static void drawCheck(GuiGraphicsExtractor graphics, float x, float z, int color) {
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(x, z);
        graphics.fill(-4, -1, -2, 1, color);
        graphics.fill(-2, 1, 0, 3, color);
        graphics.fill(0, -1, 2, 1, color);
        graphics.fill(2, -3, 4, -1, color);
        pose.popMatrix();
    }

    private static void drawFailed(GuiGraphicsExtractor graphics, float x, float z) {
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(x, z);
        for (int offset = -3; offset <= 2; offset++) {
            graphics.fill(offset, offset, offset + 1, offset + 1, 0xFFFF5555);
            graphics.fill(offset, -offset - 1, offset + 1, -offset, 0xFFFF5555);
        }
        pose.popMatrix();
    }

    private record Mask(int x, int z, int background) {}
    private record Label(long cells, int base, RoomDefinition room, SecretCount secrets,
                         RoomLabelLayout.Area area, RoomLabelLayout.Text text,
                         RoomLabelLayout.Text markerText, int status) {}

    record ClearRoom(int cell, int group, String name, String type, boolean clear, boolean complete,
                     Integer found, Integer total) {}

    record RoomDefinition(String name, int secrets) {}

    record ObservedRoom(int cell, int found, int total) {
        boolean valid() {
            return cell >= 0 && cell < CELL_COUNT && found >= 0 && found <= total && total <= 999;
        }
    }

    record SecretCount(int found, int total) {
        String display(boolean complete) {
            return (complete ? total : found) + "/" + total;
        }
    }
}
