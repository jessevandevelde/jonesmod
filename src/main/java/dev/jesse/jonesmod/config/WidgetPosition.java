package dev.jesse.jonesmod.config;

public record WidgetPosition(int x, int y) {
    public static final int STEP = 4;
    public static final int MAX_X = 40;
    public static final int MIN_Y = -32;
    public static final int MAX_Y = 8;
    public static final WidgetPosition DEFAULT = new WidgetPosition(0, 0);

    public WidgetPosition {
        x = snap(x, -MAX_X, MAX_X);
        y = snap(y, MIN_Y, MAX_Y);
    }

    private static int snap(int value, int min, int max) {
        return Math.round(Math.clamp(value, min, max) / (float) STEP) * STEP;
    }
}
