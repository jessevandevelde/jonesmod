package dev.jesse.jonesmod.dungeon;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.jesse.jonesmod.activity.ActivitySync;
import dev.jesse.jonesmod.config.DungeonMapConfig.ClearDisplay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

final class DungeonClearOverlay {
    private static final Gson GSON = new Gson();
    private static final Pattern PARTY_LINE = Pattern.compile(
        "\\b([a-z0-9_]{1,16})\\s+(?:[^\\n]*?\\s+)?\\((berserker?|tank|mage|archer|healer)\\s+[ivxlcdm0-9]+\\)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern CLASS = Pattern.compile("\\((berserker?|tank|mage|archer|healer)\\s+[ivxlcdm0-9]+\\)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern CLASS_NOTICE = Pattern.compile(
        "^\\s*Your (berserker?|tank|mage|archer|healer) stats are doubled\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CLASS_MILESTONE = Pattern.compile(
        "^\\s*(berserker?|tank|mage|archer|healer) Milestone\\b", Pattern.CASE_INSENSITIVE);
    private static final long HEARTBEAT = TimeUnit.SECONDS.toNanos(8);
    private ClientLevel level;
    private String endpoint;
    private JsonObject previous;
    private JsonObject response;
    private JsonObject soloBranch;
    private DungeonRunIdentity identity;
    private String scope;
    private DungeonMapProjection projection;
    private long nextCheck;
    private long nextSend;
    private long lastSend;
    private long lastObserved;
    private long enteredCell;
    private int generation;
    private long sequence;
    private Integer firstRoom;
    private Integer lastCell;
    private boolean historySent;
    private boolean bloodOpen;
    private long seenWitherDoors;
    private ClientLevel observationLevel;
    private String observedClass;
    private String status = "Waiting for M7.";

    private void observeLevel(ClientLevel current) {
        if (observationLevel != current) {
            observationLevel = current;
            observedClass = null;
            bloodOpen = false;
            seenWitherDoors = 0;
        }
    }

    void observeMessage(ClientLevel current, String message) {
        observeLevel(current);
        if (!bloodOpen && (message.equalsIgnoreCase("The BLOOD DOOR has been opened!")
            || message.startsWith("[BOSS] The Watcher:"))) {
            bloodOpen = true;
            nextCheck = 0;
            nextSend = 0;
        }
        var match = CLASS_NOTICE.matcher(message);
        if (match.find()) {
            observedClass = normalizeClass(match.group(1));
        } else if (observedClass == null) {
            var milestone = CLASS_MILESTONE.matcher(message);
            if (milestone.find()) {
                observedClass = normalizeClass(milestone.group(1));
            }
        }
    }

    void reset(ClientLevel current, String target) {
        if (level == current && Objects.equals(endpoint, target)) {
            return;
        }
        level = current;
        endpoint = target;
        previous = null;
        response = null;
        soloBranch = null;
        identity = null;
        scope = null;
        projection = null;
        nextCheck = nextSend = lastSend = 0;
        firstRoom = lastCell = null;
        historySent = false;
        status = "Waiting for M7.";
        generation++;
    }

    void tick(Minecraft client, ActivitySync backend, String endpoint, DungeonMap owner, ClearDisplay options,
              MapItemSavedData data, DungeonMapProjection projection, boolean finished) {
        reset(client.level, endpoint);
        observeLevel(client.level);
        long now = System.nanoTime();
        if (now < nextCheck || client.player == null) {
            return;
        }
        nextCheck = now + TimeUnit.MILLISECONDS.toNanos(400);
        if (endpoint.isBlank()) {
            status = "Set the backend URL in /jonesmod.";
            return;
        }
        if (finished) {
            if (options.history() && identity != null && previous != null && previous.get("history").getAsBoolean()
                && !historySent && now >= nextSend) {
                var finalBody = previous.deepCopy();
                finalBody.addProperty("finished", true);
                historySent = send(client, backend, finalBody,
                    identity.elapsed() + (int) TimeUnit.NANOSECONDS.toSeconds(now - lastObserved), options, now);
            }
            response = null;
            return;
        }
        if (data == null || projection == null) {
            status = "Waiting for clear priority map alignment.";
            return;
        }
        if (now < nextSend) {
            return;
        }
        String floor = owner.currentFloorLabel();
        var players = party(client);
        Member local = players.remove(client.player.getUUID());
        int partySize = options.soloTesting() ? owner.dungeonPartySize(client) : 0;
        boolean soloTesting = useSoloPlan(options, floor, partySize, !players.isEmpty());
        if (!"M7".equals(floor) && !"F7".equals(floor)) {
            response = null;
            status = floor == null ? "Waiting for the dungeon floor." : "Clear priority is unavailable on " + floor + ".";
            return;
        }
        if (!soloTesting && ("F7".equals(floor) || !options.enabled())) {
            response = null;
            status = options.soloTesting() ? floor + " party detected. Solo testing is inactive."
                : "Enable Solo testing for an F7 assignment.";
            return;
        }
        boolean history = options.history() && "M7".equals(floor) && (!soloTesting || partySize == 1);
        boolean standalone = soloTesting && !history;
        var run = standalone ? null : owner.runIdentity(client);
        if (!standalone && run == null) {
            status = "Waiting for the dungeon instance and timer.";
            return;
        }
        if (run != null && (identity == null || !identity.key().equals(run.key()))) {
            scope = DungeonSecretSync.hashScope(run.key());
        }
        identity = run;
        lastObserved = now;
        this.projection = projection;
        var geometry = DungeonSplitOverlay.read(data.colors, projection);
        if (geometry.revealed() == 0) {
            status = "Waiting for the first revealed room.";
            return;
        }
        if (observedClass != null) {
            local = new Member(observedClass, cell(client.player.getX(), client.player.getZ()));
        }
        if (local == null || client.player.isSpectator()) {
            status = "Waiting for your dungeon class in the tab list.";
            return;
        }
        var rooms = owner.roomLabels().clearRooms(geometry.revealed());
        Integer localCell = local.cell();
        if (!Objects.equals(lastCell, localCell)) {
            if (firstRoom == null && geometry.entrance() >= 0 && Objects.equals(lastCell, geometry.entrance())
                && localCell != null && localCell != geometry.entrance()) {
                firstRoom = localCell;
            }
            enteredCell = now;
            lastCell = localCell;
        }
        boolean activePuzzle = localCell != null && now - enteredCell >= TimeUnit.SECONDS.toNanos(4)
            && rooms.stream().anyMatch(room -> room.cell() == localCell && room.type().equals("puzzle") && !room.clear());
        bloodOpen |= rooms.stream().anyMatch(room -> room.type().equals("blood"));
        var player = member(local);
        if (firstRoom != null) {
            player.addProperty("firstRoom", firstRoom);
        }
        player.addProperty("working", activePuzzle);
        var body = new JsonObject();
        body.addProperty("floor", floor);
        body.addProperty("soloTesting", soloTesting);
        body.addProperty("bloodOpen", bloodOpen);
        body.addProperty("debug", options.debug());
        body.addProperty("history", history);
        var map = DungeonSplitOverlay.payload(geometry);
        seenWitherDoors |= geometry.witherDoors();
        map.addProperty("witherDoors", HexFormat.of().toHexDigits(seenWitherDoors, 15));
        body.add("geometry", map);
        body.add("rooms", GSON.toJsonTree(rooms));
        body.add("player", player);
        var observed = new ArrayList<JsonObject>();
        if (!soloTesting) {
            players.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey()).limit(4).forEach(entry -> {
                var item = member(entry.getValue());
                item.addProperty("id", entry.getKey().toString().replace("-", ""));
                observed.add(item);
            });
        }
        body.add("party", GSON.toJsonTree(observed));
        if (!body.equals(previous) || now - lastSend >= HEARTBEAT) {
            if (send(client, backend, body, identity == null ? 0 : identity.elapsed(), options, now)) {
                previous = body;
            } else if (response == null) {
                status = "Waiting to send clear priority observations to the backend.";
            }
        }
    }

    static boolean useSoloPlan(ClearDisplay options, String floor, int partySize, boolean hasTeammates) {
        if (!options.soloTesting() || partySize > 1) {
            return false;
        }
        // Without a roster header, local testing only uses an isolated request.
        return partySize == 1 || (!hasTeammates && ("F7".equals(floor) || !options.enabled()));
    }

    private boolean send(Minecraft client, ActivitySync backend, JsonObject body, int elapsed,
                         ClearDisplay options, long now) {
        var request = body.deepCopy();
        if (identity != null) {
            request.addProperty("instance", scope);
            request.addProperty("elapsed", elapsed);
        } else if (soloBranch != null && body.get("soloTesting").getAsBoolean()) {
            request.add("branch", soloBranch);
        }
        sequence = Math.max(sequence + 1, System.currentTimeMillis());
        request.addProperty("sequence", sequence);
        int sentGeneration = generation;
        return backend.planDungeonClear(client, request, result -> {
            if (sentGeneration != generation) {
                return;
            }
            response = result;
            var assigned = objective();
            soloBranch = request.get("soloTesting").getAsBoolean() && assigned != null
                ? assigned.getAsJsonObject("branch") : null;
            status = request.get("floor").getAsString() + " " + result.get("stage").getAsString()
                + ", state " + result.get("version").getAsInt()
                + (request.get("soloTesting").getAsBoolean() ? " (solo testing)" : "")
                + ", Blood " + (request.get("bloodOpen").getAsBoolean() ? "open" : "closed")
                + ", split candidates " + (result.getAsJsonArray("splits").size()
                    + result.getAsJsonArray("confirmed").size())
                + ", objective " + assignmentStatus();
            if (options.debug() && result.has("debug")) {
                LoggerFactory.getLogger("jonesmod").info("M7 clear priority {}", result.get("debug"));
            }
        }, error -> {
            if (sentGeneration == generation) {
                if (!error.equals(status)) {
                    LoggerFactory.getLogger("jonesmod").warn("Clear priority: {}", error);
                }
                status = error;
                nextSend = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                historySent = false;
            }
        }) && markSent(now);
    }

    private boolean markSent(long now) {
        lastSend = now;
        nextSend = now + TimeUnit.SECONDS.toNanos(2);
        return true;
    }

    String status() {
        return status;
    }

    private String assignmentStatus() {
        var current = objective();
        if (current == null) {
            return "none";
        }
        var cell = current.get("cell");
        return current.get("state").getAsString() + (cell == null || cell.isJsonNull() ? "" : " at cell " + cell.getAsInt());
    }

    boolean hasResult() {
        return response != null;
    }

    private static HashMap<UUID, Member> party(Minecraft client) {
        var result = new HashMap<UUID, Member>();
        var names = new HashMap<String, String>();
        var connection = client.getConnection();
        if (connection == null) {
            return result;
        }
        for (var listed : connection.getListedOnlinePlayers()) {
            var display = listed.getTabListDisplayName();
            if (display == null) {
                continue;
            }
            String text = display.getString();
            var match = PARTY_LINE.matcher(text);
            if (match.find()) {
                names.put(match.group(1).toLowerCase(Locale.ROOT), normalizeClass(match.group(2)));
            }
            var role = CLASS.matcher(text);
            var profile = listed.getProfile();
            if (role.find() && text.toLowerCase(Locale.ROOT).contains(profile.name().toLowerCase(Locale.ROOT))) {
                names.put(profile.name().toLowerCase(Locale.ROOT), normalizeClass(role.group(1)));
            }
        }
        for (var listed : connection.getListedOnlinePlayers()) {
            var profile = listed.getProfile();
            String role = names.get(profile.name().toLowerCase(Locale.ROOT));
            if (role != null) {
                var entity = client.level.getPlayerByUUID(profile.id());
                Integer cell = entity == null || entity.isSpectator() ? null : cell(entity.getX(), entity.getZ());
                result.put(profile.id(), new Member(role, cell));
            }
        }
        String own = names.get(client.player.getGameProfile().name().toLowerCase(Locale.ROOT));
        if (own != null) {
            result.put(client.player.getUUID(), new Member(own, cell(client.player.getX(), client.player.getZ())));
        }
        return result;
    }

    private static String normalizeClass(String value) {
        return value.equalsIgnoreCase("berserker") ? "berserk" : value.toLowerCase(Locale.ROOT);
    }

    private static Integer cell(double worldX, double worldZ) {
        int x = DungeonRoomLabels.roomIndex(worldX);
        int z = DungeonRoomLabels.roomIndex(worldZ);
        return x < 0 || x >= 6 || z < 0 || z >= 6 ? null : z * 6 + x;
    }

    private static JsonObject member(Member member) {
        var result = new JsonObject();
        result.addProperty("class", member.role());
        if (member.cell() != null) {
            result.addProperty("cell", member.cell());
        }
        return result;
    }

    private JsonObject objective() {
        return response == null || !response.has("objective") || response.get("objective").isJsonNull()
            ? null : response.getAsJsonObject("objective");
    }

    Component objectiveLine(ClearDisplay options) {
        var objective = objective();
        if (objective == null) {
            return bloodOpen && level != null ? Component.literal(status) : null;
        }
        if (bloodOpen && objective.get("cell").isJsonNull()) {
            return Component.literal("Waiting for an eligible room");
        }
        String action = objective.get("state").getAsString().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (!objective.get("cell").isJsonNull()) {
            action = DungeonRoomLabels.gridLocation(objective.get("cell").getAsInt()) + "  " + action;
        }
        if (objective.has("size") && objective.get("size").getAsFloat() > 0) {
            action += " · ~" + Math.round(objective.get("size").getAsFloat()) + " rooms";
        }
        return Component.literal(action + (options.confidence() && objective.has("confidence")
            ? " · " + Math.round(100 * objective.get("confidence").getAsDouble()) + "%" : ""));
    }

    Component reasonLine() {
        var objective = objective();
        if (objective == null || !objective.has("reason")) {
            return null;
        }
        return Component.literal((objective.has("leapCell") ? "Consider a spirit leap · " : "")
            + objective.get("reason").getAsString());
    }

    void draw(GuiGraphicsExtractor graphics, ClearDisplay options) {
        if (!options.priorityEnabled() || response == null || projection == null) {
            return;
        }
        if (options.splitPredictions() && options.predicted()) {
            for (var item : response.getAsJsonArray("splits")) {
                outline(graphics, item.getAsJsonObject().get("cell").getAsInt(), 0xFF42C8FF, true);
            }
            if (response.has("specials")) {
                for (var item : response.getAsJsonArray("specials")) {
                    outline(graphics, item.getAsInt(), 0xFFF4CA78, true);
                }
            }
        }
        if (options.splitPredictions() && response.has("confirmed")) {
            for (var item : response.getAsJsonArray("confirmed")) {
                outline(graphics, item.getAsJsonObject().get("cell").getAsInt(), 0xFF42C8FF, false);
            }
        }
        if (options.teammates()) {
            for (var item : response.getAsJsonArray("teammates")) {
                outline(graphics, item.getAsInt(), 0xFF8B9299, false);
            }
        }
        if (options.urgent()) {
            for (var item : response.getAsJsonArray("urgent")) {
                outline(graphics, item.getAsInt(), 0xFFFFA856, false);
            }
        }
        var current = objective();
        if (current == null) {
            return;
        }
        if (options.routes()) {
            for (JsonElement item : current.getAsJsonArray("route")) {
                int cell = item.getAsInt();
                int x = x(cell) + spacing() / 2 - 2;
                int z = z(cell) + spacing() / 2 - 2;
                graphics.fill(x, z, x + 2, z + 2, 0xFF6DEA9A);
            }
        }
        if (!current.get("cell").isJsonNull()) {
            int cell = current.get("cell").getAsInt();
            drawSelectedSplit(graphics, x(cell), z(cell), spacing() - 4);
        }
    }

    static void drawSelectedSplit(GuiGraphicsExtractor graphics, int x, int z, int size) {
        graphics.nextStratum();
        graphics.fill(x + 1, z + 1, x + size - 1, z + size - 1, 0x386DEA9A);
        graphics.outline(x, z, size, size, 0xFF6DEA9A);
        graphics.outline(x + 1, z + 1, size - 2, size - 2, 0xFF6DEA9A);
    }

    private void outline(GuiGraphicsExtractor graphics, int cell, int color, boolean dashed) {
        int x = x(cell);
        int z = z(cell);
        int width = spacing() - 4;
        if (!dashed) {
            graphics.outline(x, z, width, width, color);
            return;
        }
        for (int offset = 0; offset < width; offset += 4) {
            int length = Math.min(2, width - offset);
            graphics.fill(x + offset, z, x + offset + length, z + 1, color);
            graphics.fill(x + offset, z + width - 1, x + offset + length, z + width, color);
            graphics.fill(x, z + offset, x + 1, z + offset + length, color);
            graphics.fill(x + width - 1, z + offset, x + width, z + offset + length, color);
        }
    }

    private int spacing() {
        return Math.round(projection.pixelsPerBlock() * 32);
    }

    private int x(int cell) {
        return projection.originX() + cell % 6 * spacing();
    }

    private int z(int cell) {
        return projection.originZ() + cell / 6 * spacing();
    }

    private record Member(String role, Integer cell) {}
}
