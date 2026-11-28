package dev.jesse.jonesmod.dungeon;

record DungeonMapProjection(int originX, int originZ, float pixelsPerBlock) {
    private static final int MAP_SIZE = 128;
    private static final int ENTRANCE_COLOR = 30;
    // The Catacombs room grid starts at -200 and repeats every 32 world blocks.
    private static final int GRID_ORIGIN = -200;
    private static final int ROOM_SPACING = 32;
    private static final int MAP_DOOR_GAP = 4;

    static DungeonMapProjection calibrate(byte[] colors, int floor) {
        for (int z = 0; z < MAP_SIZE - 1; z++) {
            int row = z * MAP_SIZE;
            for (int x = 0; x < MAP_SIZE; x++) {
                int start = x;
                while (x < MAP_SIZE && colors[row + x] == ENTRANCE_COLOR) {
                    x++;
                }
                int width = x - start;
                if ((width == 16 || width == 18) && colors[row + MAP_SIZE + start] == ENTRANCE_COLOR
                    && colors[row + MAP_SIZE + x - 1] == ENTRANCE_COLOR) {
                    int spacing = width + MAP_DOOR_GAP;
                    // The early floors use fixed margins. Larger floors align to the entrance room.
                    int originX = switch (floor) {
                        case 0, 1 -> 22;
                        case 2, 3 -> 11;
                        default -> start % spacing;
                    };
                    int originZ = switch (floor) {
                        case 0 -> 22;
                        case 1, 2, 3 -> 11;
                        default -> z % spacing;
                    };
                    return new DungeonMapProjection(originX, originZ, spacing / (float) ROOM_SPACING);
                }
            }
        }
        return null;
    }

    float x(double worldX) {
        return originX + (float) (worldX - GRID_ORIGIN) * pixelsPerBlock;
    }

    float z(double worldZ) {
        return originZ + (float) (worldZ - GRID_ORIGIN) * pixelsPerBlock;
    }
}
