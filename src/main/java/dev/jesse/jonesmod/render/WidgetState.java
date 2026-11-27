package dev.jesse.jonesmod.render;

import dev.jesse.jonesmod.activity.Track;

public interface WidgetState {
    Track jonesmod$track();

    boolean jonesmod$isLocalPreview();

    void jonesmod$setTrack(Track track, boolean localPreview);
}
