package dev.jesse.jonesmod.dungeon;

import dev.jesse.jonesmod.activity.ActivitySync;
import dev.jesse.jonesmod.config.DungeonMapConfig.ClearDisplay;
import dev.jesse.jonesmod.config.DungeonMapConfig.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class DungeonMap {
    private static final Pattern FLOOR = Pattern.compile("The\\s+Catacombs\\s*\\(\\s*([FM][0-7]|Entrance|E)\\s*\\)",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern FORMATTING = Pattern.compile("(?i)\u00a7[0-9A-FK-OR]");
    private static final Pattern PARTY_SIZE = Pattern.compile(
        "(?i)^(?:dungeon\\s+)?party(?: members)?\\s*[:(]\\s*([1-5])\\s*\\)?\\s*:?$");
    private static final int MAP_SLOT = 8;
    private static final BlockPos CATACOMBS_SPAWN = new BlockPos(0, 100, 0);
    // Hypixel's dungeon map ID when the hotbar stack does not expose its map component.
    private static final MapId DEFAULT_DUNGEON_MAP_ID = new MapId(1024);
    // Boss room bounds for floors 1–7 from NoammAddons' LocationUtils.
    private static final AABB[] BOSS_ROOMS = {
        new AABB(-72, 55, -40, -14, 146, 49),
        new AABB(-40, 54, -40, 24, 99, 59),
        new AABB(-40, 64, -40, 42, 118, 37),
        new AABB(-40, 53, -40, 50, 112, 47),
        new AABB(-40, 53, -8, 50, 112, 118),
        new AABB(-40, 51, -8, 22, 110, 134),
        new AABB(-8, 0, -8, 134, 254, 147)
    };

    private final MapRenderState renderState = new MapRenderState();
    private final DungeonMapMarkers markers = new DungeonMapMarkers();
    private final DungeonRoomLabels roomLabels = new DungeonRoomLabels();
    private final DungeonMapStats stats = new DungeonMapStats();
    private final DungeonSplitOverlay splits = new DungeonSplitOverlay();
    private final DungeonClearOverlay clear = new DungeonClearOverlay();
    private final View mapOnly = new View(renderState, null, roomLabels, stats, splits, clear);
    private final View mapWithMarkers = new View(renderState, markers, roomLabels, stats, splits, clear);
    private ClientLevel level;
    private MapId mapId;
    private boolean inBoss;
    private int currentFloor = -1;
    private String currentFloorLabel;
    private ServerTransfer pendingTransfer;
    private String transferInstance;
    private String transferFloor;
    private String queuedFloor;
    private long queuedAt;
    private long levelJoinedAt;
    private ClientLevel countdownLevel;
    private long expectedStart;
    private ClientLevel finishedLevel;

    public void tick(Minecraft client, Settings settings) {
        if (level != client.level) {
            levelJoinedAt = System.nanoTime();
            transferInstance = null;
            transferFloor = null;
            currentFloorLabel = null;
            if (countdownLevel != client.level) {
                countdownLevel = null;
            }
            if (finishedLevel != client.level) {
                finishedLevel = null;
            }
            mapId = null;
            markers.update(null);
            roomLabels.reset();
            stats.reset();
            splits.reset();
        }
        level = client.level;
        inBoss = false;
        if (level == null || client.player == null || !onHypixel(client)) {
            mapId = null;
            markers.update(null);
            roomLabels.reset();
            return;
        }

        var scoreboard = level.getScoreboard();
        var team = client.player.getTeam();
        var teamSlot = team == null ? null : DisplaySlot.teamColorToSlot(team.getColor());
        bindTransfer();
        String floorLabel = floorLabel(scoreboard, teamSlot);
        if (floorLabel == null) {
            floorLabel = transferFloor;
        }
        currentFloorLabel = floorLabel;
        int floor = floorNumber(floorLabel);
        currentFloor = floor;
        ItemStack hotbarMap = client.player.getInventory().getItem(MAP_SLOT);
        boolean magicalMap = isMagicalMap(hotbarMap);
        var respawn = level.getRespawnData();
        if (floor < 0 && !magicalMap && (respawn == null || !CATACOMBS_SPAWN.equals(respawn.pos()))) {
            mapId = null;
            markers.update(null);
            roomLabels.reset();
            stats.reset();
            return;
        }

        MapId itemMapId = hotbarMap.is(Items.FILLED_MAP) ? hotbarMap.get(DataComponents.MAP_ID) : null;
        if (itemMapId != null) {
            mapId = itemMapId;
        } else if (mapId == null) {
            mapId = DEFAULT_DUNGEON_MAP_ID;
        }
        inBoss = floor > 0 && BOSS_ROOMS[floor - 1].contains(client.player.position());
        MapId available = availableMapId();
        var data = available == null ? null : level.getMapData(available);
        markers.update(data, floor, inBoss, client.player);
        roomLabels.update(level, data, markers.projection(), inBoss, client.font);
        if (settings.extraInfo()) {
            var objective = teamSlot == null ? null : scoreboard.getDisplayObjective(teamSlot);
            if (objective == null) {
                objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
            }
            stats.update(client.getConnection(), floorLabel,
                stats.needsUpdate() && objective != null ? sidebarLines(scoreboard, objective) : List.of());
        }
    }

    public void updateSplits(Minecraft client, Settings settings, ActivitySync backend, String endpoint) {
        boolean active = settings.enabled() && settings.clear().priorityEnabled() && runActive(client);
        clear.reset(active ? client.level : null, endpoint);
        if (active) {
            var available = !inBoss ? availableMapId() : null;
            clear.tick(client, backend, endpoint, this, settings.clear(),
                available == null ? null : level.getMapData(available), markers.projection(), finishedLevel == level);
        }
        if (!settings.clear().splitPredictions() || !settings.clear().predicted()
            || splitBlocker(client, settings.enabled(), endpoint) != null
            || (active && clear.hasResult())) {
            splits.reset();
            return;
        }
        var available = availableMapId();
        splits.tick(client, backend, endpoint, available == null ? null : level.getMapData(available),
            markers.projection());
    }

    private String splitBlocker(Minecraft client, boolean enabled, String endpoint) {
        if (!enabled) {
            return "Dungeon map is disabled.";
        }
        if (endpoint.isBlank()) {
            return "Set the backend URL in /jonesmod.";
        }
        if (!runActive(client) || inBoss || finishedLevel == level) {
            return "Enter a dungeon and stay in the exploration area.";
        }
        if (currentFloor >= 0 && currentFloor != 7) {
            return "Split predictions are enabled for F7/M7.";
        }
        return null;
    }

    public String splitStatus(Minecraft client, boolean enabled, String endpoint) {
        if (clear.hasResult()) {
            return clear.status();
        }
        String blocker = splitBlocker(client, enabled, endpoint);
        return (blocker == null ? splits.status() : blocker) + " " + clear.status();
    }

    public static int testSplits(Minecraft client, ActivitySync backend, String endpoint, Consumer<String> feedback) {
        if (endpoint.isBlank()) {
            feedback.accept("Set the backend URL in /jonesmod.");
            return 0;
        }
        return DungeonSplitOverlay.test(client, backend, feedback);
    }

    public void onMessage(Minecraft client, Component message) {
        String line = FORMATTING.matcher(message.getString()).replaceAll("");
        String instance = DungeonRunIdentity.transferInstance(line);
        String entryFloor = DungeonRunIdentity.entryFloor(line);
        int countdown = DungeonRunIdentity.countdown(line);
        if ((instance != null || entryFloor != null || countdown > 0) && onHypixel(client)) {
            long now = System.nanoTime();
            if (entryFloor != null) {
                queuedFloor = entryFloor;
                queuedAt = now;
            }
            if (instance != null) {
                String requested = now - queuedAt <= TimeUnit.SECONDS.toNanos(20) ? queuedFloor : null;
                pendingTransfer = new ServerTransfer(client.level, instance, requested, now);
                queuedFloor = null;
            }
            if (countdown > 0 && client.level != null) {
                countdownLevel = client.level;
                expectedStart = now + TimeUnit.SECONDS.toNanos(countdown);
            }
        }
        if (client.level != null && onHypixel(client)) {
            String notice = line.strip();
            clear.observeMessage(client.level, notice);
        }
        if (mapId != null && level == client.level) {
            if (line.stripLeading().startsWith("Team Score:")) {
                finishedLevel = level;
            }
            stats.onMessage(line);
        }
    }

    public void onActionBar(Minecraft client, Component message) {
        var player = client.player;
        if (mapId != null && level == client.level && !inBoss && player != null && !player.isSpectator()) {
            roomLabels.onActionBar(player.getX(), player.getZ(), FORMATTING.matcher(message.getString()).replaceAll(""));
        }
    }

    boolean runActive(Minecraft client) {
        return mapId != null && level == client.level && client.player != null;
    }

    int dungeonPartySize(Minecraft client) {
        // Hypixel's dungeon tab header gives the roster size even with a replaced sidebar.
        var connection = client.getConnection();
        if (connection != null) {
            for (var entry : connection.getListedOnlinePlayers()) {
                var name = entry.getTabListDisplayName();
                if (name != null) {
                    var size = PARTY_SIZE.matcher(scoreText(name.getString()).strip());
                    if (size.matches()) {
                        return Integer.parseInt(size.group(1));
                    }
                }
            }
        }
        var scoreboard = level.getScoreboard();
        var team = client.player.getTeam();
        var slot = team == null ? null : DisplaySlot.teamColorToSlot(team.getColor());
        var sidebar = slot == null ? null : scoreboard.getDisplayObjective(slot);
        if (sidebar != null && sidebarLines(scoreboard, sidebar).stream().anyMatch(DungeonMap::soloLine)) {
            return 1;
        }
        sidebar = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if ((sidebar != null && sidebarLines(scoreboard, sidebar).stream().anyMatch(DungeonMap::soloLine))
            || scoreboard.getPlayerTeams().stream().anyMatch(entry ->
                soloLine(entry.getPlayerPrefix().getString() + entry.getPlayerSuffix().getString()))) {
            return 1;
        }
        return 0;
    }

    private static boolean soloLine(String line) {
        return scoreText(line).strip().equalsIgnoreCase("Solo");
    }

    private static final Pattern SCORE_GLYPHS = Pattern.compile("[^\\x20-\\x7e]");

    private static String scoreText(String line) {
        return SCORE_GLYPHS.matcher(FORMATTING.matcher(line).replaceAll("").replace('\u00a0', ' ')).replaceAll("");
    }

    String currentFloorLabel() {
        return currentFloorLabel;
    }

    DungeonRunIdentity runIdentity(Minecraft client) {
        if (!runActive(client) || finishedLevel == level) {
            return null;
        }
        Scoreboard scoreboard = level.getScoreboard();
        var team = client.player.getTeam();
        var teamSlot = team == null ? null : DisplaySlot.teamColorToSlot(team.getColor());
        String floor = currentFloorLabel;
        var lines = new ArrayList<String>();
        for (PlayerTeam scoreboardTeam : scoreboard.getPlayerTeams()) {
            lines.add(scoreText(scoreboardTeam.getPlayerPrefix().getString()
                + scoreboardTeam.getPlayerSuffix().getString()));
        }
        var objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (objective != null) {
            lines.addAll(sidebarLines(scoreboard, objective));
        }
        objective = teamSlot == null ? null : scoreboard.getDisplayObjective(teamSlot);
        if (objective != null && teamSlot != DisplaySlot.SIDEBAR) {
            lines.addAll(sidebarLines(scoreboard, objective));
        }
        return DungeonRunIdentity.fromSidebar(floor, lines, transferInstance, elapsedFromCountdown());
    }

    private void bindTransfer() {
        if (transferInstance == null && pendingTransfer != null) {
            long window = TimeUnit.SECONDS.toNanos(15);
            if (pendingTransfer.level() != level && Math.abs(pendingTransfer.observedAt() - levelJoinedAt) <= window) {
                transferInstance = pendingTransfer.instance();
                transferFloor = pendingTransfer.floor();
                pendingTransfer = null;
            }
        }
    }

    private int elapsedFromCountdown() {
        if (countdownLevel != level) {
            return -1;
        }
        return (int) TimeUnit.NANOSECONDS.toSeconds(Math.max(0, System.nanoTime() - expectedStart));
    }

    DungeonRoomLabels roomLabels() {
        return roomLabels;
    }

    private static boolean isMagicalMap(ItemStack stack) {
        return stack.is(Items.FILLED_MAP)
            && FORMATTING.matcher(stack.getHoverName().getString()).replaceAll("").contains("Magical Map");
    }

    public String previewStatus(Minecraft client) {
        if (mapId == null || level != client.level) {
            return "Catacombs not detected";
        }
        return availableMapId() == null ? "Waiting for Hypixel's map data" : "Live dungeon map";
    }

    public View mapForDisplay(Minecraft client, boolean hideInBoss, boolean showMarkers) {
        if (mapId == null || level != client.level || (hideInBoss && inBoss)) {
            return null;
        }
        MapId available = availableMapId();
        if (available == null) {
            return null;
        }
        renderState.texture = client.getMapTextureManager().prepareMapTexture(available, level.getMapData(available));
        return showMarkers ? mapWithMarkers : mapOnly;
    }

    public static final class View {
        private final MapRenderState map;
        private final DungeonMapMarkers markers;
        private final DungeonRoomLabels roomLabels;
        private final DungeonMapStats stats;
        private final DungeonSplitOverlay splits;
        private final DungeonClearOverlay clear;

        private View(MapRenderState map, DungeonMapMarkers markers, DungeonRoomLabels roomLabels,
                     DungeonMapStats stats, DungeonSplitOverlay splits, DungeonClearOverlay clear) {
            this.map = map;
            this.markers = markers;
            this.roomLabels = roomLabels;
            this.stats = stats;
            this.splits = splits;
            this.clear = clear;
        }

        DungeonMapStats.Lines stats() {
            return stats.lines();
        }

        Component objective(ClearDisplay options) {
            return clear.objectiveLine(options);
        }

        Component reason() {
            return clear.reasonLine();
        }

        void draw(GuiGraphicsExtractor graphics, boolean showRoomNames, ClearDisplay options) {
            graphics.map(map);
            roomLabels.drawMasks(graphics);
            if (markers != null) {
                markers.draw(graphics);
            }
            graphics.nextStratum();
            splits.draw(graphics);
            roomLabels.draw(graphics, Minecraft.getInstance().font, showRoomNames);
            clear.draw(graphics, options);
        }
    }

    private MapId availableMapId() {
        if (level.getMapData(mapId) != null) {
            return mapId;
        }
        return level.getMapData(DEFAULT_DUNGEON_MAP_ID) == null ? null : DEFAULT_DUNGEON_MAP_ID;
    }

    private static boolean onHypixel(Minecraft client) {
        var connection = client.getConnection();
        String brand = connection == null ? null : connection.serverBrand();
        if (brand != null && brand.toLowerCase(Locale.ROOT).contains("hypixel")) {
            return true;
        }
        var server = client.getCurrentServer();
        if (server == null) {
            return false;
        }
        String host = server.ip.strip().toLowerCase(Locale.ROOT).split(":", 2)[0];
        return host.equals("hypixel.net") || host.endsWith(".hypixel.net");
    }

    static int floor(Scoreboard scoreboard, DisplaySlot teamSidebar) {
        return floorNumber(floorLabel(scoreboard, teamSidebar));
    }

    private static int floorNumber(String floor) {
        if (floor == null) {
            return -1;
        }
        return floor.length() == 2 ? floor.charAt(1) - '0' : 0;
    }

    private static String floorLabel(Scoreboard scoreboard, DisplaySlot teamSidebar) {
        if (teamSidebar != null) {
            String teamFloor = floorInSidebar(scoreboard, teamSidebar);
            if (teamFloor != null) {
                return teamFloor;
            }
        }
        String floor = floorInSidebar(scoreboard, DisplaySlot.SIDEBAR);
        if (floor == null) {
            for (var team : scoreboard.getPlayerTeams()) {
                floor = floorInLine(team.getPlayerPrefix().getString() + team.getPlayerSuffix().getString());
                if (floor != null) {
                    break;
                }
            }
        }
        return floor;
    }

    private static String floorInSidebar(Scoreboard scoreboard, DisplaySlot slot) {
        var sidebar = scoreboard.getDisplayObjective(slot);
        if (sidebar == null) {
            return null;
        }
        for (var entry : scoreboard.listPlayerScores(sidebar)) {
            if (entry.isHidden()) {
                continue;
            }
            String floor = floorInLine(sidebarLine(scoreboard, entry));
            if (floor != null) {
                return floor;
            }
        }
        return null;
    }

    private static String floorInLine(String line) {
        var match = FLOOR.matcher(scoreText(line));
        return match.find() && !line.toLowerCase(Locale.ROOT).contains("queue")
            ? match.group(1).toUpperCase(Locale.ROOT) : null;
    }

    private static List<String> sidebarLines(Scoreboard scoreboard, Objective sidebar) {
        return scoreboard.listPlayerScores(sidebar).stream()
            .filter(entry -> !entry.isHidden()).map(entry -> sidebarLine(scoreboard, entry)).toList();
    }

    private static String sidebarLine(Scoreboard scoreboard, PlayerScoreEntry entry) {
        var display = PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(entry.owner()), entry.ownerName());
        return FORMATTING.matcher(display.getString()).replaceAll("");
    }

    private record ServerTransfer(ClientLevel level, String instance, String floor, long observedAt) {}
}
