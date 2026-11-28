package dev.jesse.jonesmod.dungeon;

import java.util.Locale;
import java.util.regex.Pattern;

record DungeonRunIdentity(String instance, String floor, int elapsed) {
    private static final int MAX_ELAPSED = 14_400;
    private static final Pattern INSTANCE = Pattern.compile(
        "\\b\\d{2}/\\d{2}/\\d{2}\\s+(?:mini|m)?(\\d{1,5}[a-z]{1,3})(?![a-z0-9])",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern TIME = Pattern.compile(
        "\\bTime Elapsed:\\s*(?:(\\d{1,2})h\\s*)?(?:(\\d{1,2})m\\s*)?(?:(\\d{1,2})s)?",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern TRANSFER = Pattern.compile(
        "^\\s*Sending to server mini(\\d{1,5}[a-z]{1,3})\\.{3}\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern COUNTDOWN = Pattern.compile("^\\s*Starting in ([1-9]|1[0-5]) seconds?\\.\\s*$");
    private static final Pattern ENTRY = Pattern.compile(
        "\\bentered The Catacombs, Floor (VII|VI|IV|III|II|V|I)!",
        Pattern.CASE_INSENSITIVE);

    static DungeonRunIdentity fromSidebar(String floor, Iterable<String> lines, String transferInstance,
                                          int countdownElapsed) {
        if (floor == null) {
            return null;
        }
        String instance = transferInstance;
        int elapsed = countdownElapsed;
        for (String line : lines) {
            var server = INSTANCE.matcher(line);
            if (server.find()) {
                instance = server.group(1).toLowerCase(Locale.ROOT);
            }
            var time = TIME.matcher(line);
            if (time.find() && (time.group(1) != null || time.group(2) != null || time.group(3) != null)) {
                elapsed = 3600 * unit(time.group(1)) + 60 * unit(time.group(2)) + unit(time.group(3));
            }
        }
        return instance == null || elapsed < 0 || elapsed > MAX_ELAPSED
            ? null : new DungeonRunIdentity(instance, floor, elapsed);
    }

    static String transferInstance(String message) {
        var transfer = TRANSFER.matcher(message);
        return transfer.matches() ? transfer.group(1).toLowerCase(Locale.ROOT) : null;
    }

    static int countdown(String message) {
        var match = COUNTDOWN.matcher(message);
        return match.matches() ? Integer.parseInt(match.group(1)) : -1;
    }

    static String entryFloor(String message) {
        var match = ENTRY.matcher(message);
        if (!match.find()) {
            return null;
        }
        return "F" + switch (match.group(1).toUpperCase(Locale.ROOT)) {
            case "I" -> 1;
            case "II" -> 2;
            case "III" -> 3;
            case "IV" -> 4;
            case "V" -> 5;
            case "VI" -> 6;
            default -> 7;
        };
    }

    private static int unit(String value) {
        return value == null ? 0 : Integer.parseInt(value);
    }

    String key() {
        return "hypixel:catacombs:" + instance + ":" + floor;
    }
}
