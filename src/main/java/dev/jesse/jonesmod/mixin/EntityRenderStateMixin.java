package dev.jesse.jonesmod.mixin;

import dev.jesse.jonesmod.activity.Track;
import dev.jesse.jonesmod.render.WidgetState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderState.class)
abstract class EntityRenderStateMixin implements WidgetState {
    @Unique
    private Track jonesmod$track;

    @Unique
    private boolean jonesmod$localPreview;

    @Override
    public Track jonesmod$track() {
        return jonesmod$track;
    }

    @Override
    public boolean jonesmod$isLocalPreview() {
        return jonesmod$localPreview;
    }

    @Override
    public void jonesmod$setTrack(Track track, boolean localPreview) {
        jonesmod$track = track;
        jonesmod$localPreview = localPreview;
    }
}
