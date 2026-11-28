package dev.jesse.jonesmod.dungeon;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.phys.AABB;

import java.util.Locale;
import java.util.regex.Pattern;

public final class DungeonMap {
    private static final Pattern FLOOR = Pattern.compile("The\\s+Catacombs\\s*\\(\\s*([FM][0-7]|Entrance|E)\\s*\\)",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern FORMATTING = Pattern.compile("(?i)\u00a7[0-9A-FK-OR]");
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
    private final View mapOnly = new View(renderState, null);
    private final View mapWithMarkers = new View(renderState, markers);
    private ClientLevel level;
    private MapId mapId;
    private boolean inBoss;

    public void tick(Minecraft client) {
        if (level != client.level) {
            mapId = null;
            markers.update(null);
        }
        level = client.level;
        inBoss = false;
        if (level == null || client.player == null || !onHypixel(client)) {
            mapId = null;
            markers.update(null);
            return;
        }

        var scoreboard = level.getScoreboard();
        var team = client.player.getTeam();
        int floor = floor(scoreboard, team == null ? null : DisplaySlot.teamColorToSlot(team.getColor()));
        ItemStack hotbarMap = client.player.getInventory().getItem(MAP_SLOT);
        boolean magicalMap = isMagicalMap(hotbarMap);
        var respawn = level.getRespawnData();
        if (floor < 0 && !magicalMap && (respawn == null || !CATACOMBS_SPAWN.equals(respawn.pos()))) {
            mapId = null;
            markers.update(null);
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
        markers.update(available == null ? null : level.getMapData(available), floor, inBoss, client.player);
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

        private View(MapRenderState map, DungeonMapMarkers markers) {
            this.map = map;
            this.markers = markers;
        }

        void draw(GuiGraphicsExtractor graphics) {
            graphics.map(map);
            if (markers != null) {
                markers.draw(graphics);
            }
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
        if (teamSidebar != null) {
            int teamFloor = floorInSidebar(scoreboard, teamSidebar);
            if (teamFloor >= 0) {
                return teamFloor;
            }
        }
        return floorInSidebar(scoreboard, DisplaySlot.SIDEBAR);
    }

    private static int floorInSidebar(Scoreboard scoreboard, DisplaySlot slot) {
        var sidebar = scoreboard.getDisplayObjective(slot);
        if (sidebar == null) {
            return -1;
        }
        for (var entry : scoreboard.listPlayerScores(sidebar)) {
            if (entry.isHidden()) {
                continue;
            }
            var display = PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(entry.owner()), entry.ownerName());
            String line = FORMATTING.matcher(display.getString()).replaceAll("");
            var match = FLOOR.matcher(line);
            if (match.find() && !line.toLowerCase(Locale.ROOT).contains("queue")) {
                String label = match.group(1);
                char last = label.charAt(label.length() - 1);
                return last >= '0' && last <= '7' ? last - '0' : 0;
            }
        }
        return -1;
    }
}
