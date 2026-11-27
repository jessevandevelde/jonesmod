package dev.jesse.jonesmod.activity;

import java.net.URI;

public record Track(String id, String title, String artist, String artwork) {
    public Track {
        if (!id.matches("[A-Za-z0-9]{22}")) {
            throw new IllegalArgumentException("Invalid Spotify track ID");
        }
        title = clean(title);
        artist = clean(artist);
        if (!artwork.matches("https://i\\.scdn\\.co/image/[a-f0-9]{40,64}")) {
            artwork = "";
        }
    }

    public URI spotifyUrl() {
        return URI.create("https://open.spotify.com/track/" + id);
    }

    private static String clean(String text) {
        return text.replaceAll("[\\p{Cc}\\x{00A7}]", "").strip();
    }
}
