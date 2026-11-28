package dev.jesse.jonesmod.dungeon;

import net.minecraft.ChatFormatting;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.Locale;
import java.util.regex.Pattern;

final class DungeonMapStats {
    private static final Pattern TAB_STAT = Pattern.compile(
        "^\\s*(Secrets Found|Crypts|Completed Rooms|Deaths|Team Score|Score)\\s*[:(]\\s*[^\\d]*?(\\d+(?:\\.\\d+)?)\\s*(%)?",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern CLEAR = Pattern.compile("Cleared:\\s*(\\d+)%\\s*\\((\\d+)\\)");
    private static final Pattern ELAPSED = Pattern.compile(
        "Time Elapsed:\\s*(?:(\\d+)h\\s*)?(?:(\\d+)m\\s*)?(?:(\\d+)s)?");
    private static final Pattern TEAM_SCORE = Pattern.compile("^\\s*Team Score:\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEATH = Pattern.compile("^\\s*☠\\s+.+?\\s+became a ghost[!.]?\\s*$");
    private static final Pattern UNSOLVED_PUZZLE = Pattern.compile("^\\s*[^:]+:\\s*\\[[✖✦]\\]");
    private static final double[] SECRETS_REQUIRED = {0.30, 0.30, 0.40, 0.50, 0.60, 0.70, 0.85, 1.0};
    private static final int[] NORMAL_TIME = {600, 600, 600, 600, 720, 600, 720, 840};
    private static final int[] MASTER_TIME = {480, 480, 480, 480, 480, 480, 600, 840};

    static final Lines EXAMPLE = lines(5, 47, 3, 134, true, 0, 1, true, false);
    private static final Lines EMPTY = lines(-1, -1, -1, -1, false, 0, 0, false, false);
    private int tickDelay;
    private int chatDeaths;
    private int finalScore = -1;
    private int bats;
    private boolean mimic;
    private boolean prince;
    private Lines lines = EMPTY;

    void reset() {
        tickDelay = 0;
        chatDeaths = 0;
        finalScore = -1;
        bats = 0;
        mimic = false;
        prince = false;
        lines = EMPTY;
    }

    void onMessage(String message) {
        String line = message.strip();
        var score = TEAM_SCORE.matcher(line);
        if (score.find()) {
            finalScore = Integer.parseInt(score.group(1));
        } else if (DEATH.matcher(line).matches()) {
            chatDeaths++;
        } else {
            switch (line.toLowerCase(Locale.ROOT)) {
                case "a bat has been slain. +1 bonus score" -> bats++;
                case "a prince falls. +1 bonus score" -> prince = true;
                case "a mimic has been slain. +2 bonus score", "charm you charmed a mimic and captured its shard." ->
                    mimic = true;
                default -> { return; }
            }
        }
        tickDelay = 0;
    }

    void update(ClientPacketListener connection, String floor, Iterable<String> sidebar) {
        if (connection == null || tickDelay-- > 0) {
            return;
        }
        tickDelay = 9;
        var stats = new Sample();
        for (var player : connection.getListedOnlinePlayers()) {
            var display = player.getTabListDisplayName();
            if (display != null) {
                stats.readTab(display.getString());
            }
        }
        for (var line : sidebar) {
            stats.readSidebar(line);
        }
        int deaths = Math.max(chatDeaths, stats.deaths);
        int score = finalScore >= 0 ? finalScore : stats.score;
        boolean estimated = score < 0;
        if (estimated) {
            score = stats.estimate(floor, deaths, bats + (mimic ? 2 : 0) + (prince ? 1 : 0));
        }
        lines = lines(stats.secrets, stats.totalSecrets(), stats.crypts, score, estimated, deaths, bats, mimic, prince);
    }

    boolean needsUpdate() {
        return tickDelay <= 0;
    }

    Lines lines() {
        return lines;
    }

    private static Lines lines(int secrets, int total, int crypts, int score, boolean estimated, int deaths, int bats,
                               boolean mimic, boolean prince) {
        var upper = Component.empty()
            .append(part("Secrets ", ChatFormatting.GOLD))
            .append(part(value(secrets) + (total > 0 ? "/" + total : ""), ChatFormatting.AQUA))
            .append(part("   C" + value(crypts), crypts >= 5 ? ChatFormatting.GREEN : ChatFormatting.YELLOW))
            .append(part("  B" + bats, bats > 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        var lower = Component.empty()
            .append(part("Score ", ChatFormatting.GOLD))
            .append(part((estimated && score >= 0 ? "~" : "") + value(score),
                score >= 300 ? ChatFormatting.GREEN : ChatFormatting.AQUA))
            .append(part("   Deaths ", ChatFormatting.RED))
            .append(part(value(deaths), ChatFormatting.WHITE))
            .append(part("  M", mimic ? ChatFormatting.GREEN : ChatFormatting.GRAY))
            .append(part(" P", prince ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        return new Lines(upper, lower);
    }

    private static MutableComponent part(String text, ChatFormatting color) {
        return Component.literal(text).withStyle(color);
    }

    private static String value(int value) {
        return value < 0 ? "-" : Integer.toString(value);
    }

    record Lines(Component first, Component second) {}

    static final class Sample {
        int secrets = -1;
        int crypts = -1;
        int completed = -1;
        int deaths = -1;
        int score = -1;
        int clearPercent;
        int roomCount;
        int elapsed = -1;
        int unsolvedPuzzles;
        double secretPercent = -1;

        void readTab(String text) {
            if (UNSOLVED_PUZZLE.matcher(text).find()) {
                unsolvedPuzzles++;
            }
            var match = TAB_STAT.matcher(text);
            if (!match.find()) {
                return;
            }
            double number = Double.parseDouble(match.group(2));
            int count = (int) number;
            switch (match.group(1).toLowerCase(Locale.ROOT)) {
                case "secrets found" -> {
                    if (match.group(3) != null) {
                        secretPercent = number;
                    } else {
                        secrets = count;
                    }
                }
                case "crypts" -> crypts = count;
                case "completed rooms" -> completed = count;
                case "deaths" -> deaths = count;
                case "team score", "score" -> score = count;
            }
        }

        void readSidebar(String text) {
            readTab(text);
            var clear = CLEAR.matcher(text);
            if (clear.find()) {
                clearPercent = Integer.parseInt(clear.group(1));
                roomCount = Integer.parseInt(clear.group(2));
            }
            var time = ELAPSED.matcher(text);
            if (time.find()) {
                elapsed = unit(time.group(1)) * 3600 + unit(time.group(2)) * 60 + unit(time.group(3));
            }
        }

        int totalSecrets() {
            return secrets > 0 && secretPercent > 0 ? (int) Math.round(secrets * 100 / secretPercent) : -1;
        }

        int estimate(String floor, int deaths, int bonus) {
            if (floor == null || secretPercent < 0 || completed < 0 || elapsed < 0) {
                return -1;
            }
            int total = clearPercent > 0 && completed > 0
                ? Math.max(completed, (int) Math.floor(completed * 100.0 / clearPercent + 0.4)) : roomCount;
            if (total <= 0) {
                return -1;
            }
            boolean master = floor.startsWith("M");
            int number = floor.length() == 2 ? floor.charAt(1) - '0' : 0;
            double secretRequirement = master ? 1 : SECRETS_REQUIRED[number];
            int speedLimit = (master ? MASTER_TIME : NORMAL_TIME)[number];
            double overtime = Math.max(0, (elapsed - speedLimit) * 100.0 / speedLimit);
            double speedPenalty = Math.min(overtime, 20) / 2
                + Math.clamp(overtime - 20, 0, 20) / 3.5
                + Math.clamp(overtime - 40, 0, 10) / 4
                + Math.clamp(overtime - 50, 0, 10) / 5
                + Math.max(0, overtime - 60) / 6;
            double completion = Math.min(1, completed / (double) total);
            int skill = Math.max(20, 20 + (int) (80 * completion) - 10 * unsolvedPuzzles
                - Math.max(0, deaths * 2 - 1));
            int exploration = (int) (60 * completion) + (int) Math.min(40, secretPercent * 0.4 / secretRequirement);
            return skill + exploration + Math.min(5, Math.max(0, crypts)) + bonus
                + Math.max(0, (int) (100 - speedPenalty));
        }

        private static int unit(String value) {
            return value == null ? 0 : Integer.parseInt(value);
        }
    }
}
