package dev.jesse.jonesmod.activity;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class ListeningCache {
    private record Entry(Track track, long expiresAt) {
    }

    private volatile Map<String, Entry> entries = Map.of();

    public void replace(JsonArray tracks, Set<String> requested, long sentAt) {
        Map<String, Entry> updated = new HashMap<>();
        for (var item : tracks) {
            JsonObject row = item.getAsJsonObject();
            String uuid = row.get("uuid").getAsString();
            int ttl = Math.clamp(row.get("ttl").getAsInt(), 0, 28);
            if (requested.contains(uuid) && ttl > 0) {
                Track track = new Track(row.get("id").getAsString(), row.get("title").getAsString(),
                    row.get("artist").getAsString(), row.get("artwork").getAsString());
                updated.put(uuid, new Entry(track, sentAt + TimeUnit.SECONDS.toNanos(ttl)));
            }
        }
        entries = Map.copyOf(updated);
    }

    public Track get(UUID uuid) {
        Entry entry = entries.get(compact(uuid));
        return entry != null && System.nanoTime() < entry.expiresAt() ? entry.track() : null;
    }

    public void clear() {
        entries = Map.of();
    }

    public static String compact(UUID uuid) {
        return uuid.toString().replace("-", "");
    }
}
