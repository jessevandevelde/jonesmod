package dev.jesse.jonesmod.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.jesse.jonesmod.JonesModClient;
import dev.jesse.jonesmod.activity.Track;
import dev.jesse.jonesmod.render.WidgetState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void jonesmod$extractTrack(Entity entity, EntityRenderState state, float partialTick, CallbackInfo info) {
        Track track = null;
        var mod = JonesModClient.instance();
        var client = Minecraft.getInstance();
        boolean localPreview = entity == client.player;
        if (mod != null && entity instanceof AbstractClientPlayer player && client.player != null
            && !player.isInvisibleTo(client.player) && !player.isSpectator()
            && (!localPreview || (client.getCameraEntity() == player && !client.options.getCameraType().isFirstPerson()))) {
            track = mod.activity().cache().get(player.getUUID());
        }
        ((WidgetState) state).jonesmod$setTrack(track, localPreview);
    }

    @Inject(method = "submit", at = @At("TAIL"))
    private void jonesmod$submitLocalPreview(EntityRenderState state, PoseStack pose, SubmitNodeCollector collector,
                                           CameraRenderState camera, CallbackInfo info) {
        WidgetState widget = (WidgetState) state;
        if (!widget.jonesmod$isLocalPreview() || widget.jonesmod$track() == null) {
            return;
        }

        // Vanilla hides your own nametag, so use the avatar's height as the anchor.
        Vec3 attachment = new Vec3(0, state.boundingBoxHeight - 0.25, 0);
        jonesmod$renderWidget(state, pose, collector, camera, widget.jonesmod$track(), attachment, 0);
    }

    @Inject(
        method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;"
            + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V",
        at = @At("TAIL")
    )
    private void jonesmod$submitWidget(EntityRenderState state, PoseStack pose, SubmitNodeCollector collector,
                                     CameraRenderState camera, int nameOffset, CallbackInfo info) {
        WidgetState widget = (WidgetState) state;
        Track track = widget.jonesmod$track();
        if (widget.jonesmod$isLocalPreview() || track == null || state.nameTag == null
            || state.nameTagAttachment == null) {
            return;
        }

        jonesmod$renderWidget(state, pose, collector, camera, track, state.nameTagAttachment, nameOffset);
    }

    @Unique
    private static void jonesmod$renderWidget(EntityRenderState state, PoseStack pose, SubmitNodeCollector collector,
                                             CameraRenderState camera, Track track, Vec3 attachment, int nameOffset) {
        Vec3 origin = new Vec3(state.x, state.y, state.z);
        if (camera.pos.distanceToSqr(origin) > 16 * 16) {
            return;
        }

        var client = Minecraft.getInstance();
        Entity viewer = client.getCameraEntity();
        Vec3 anchor = origin.add(attachment).add(0, 0.5, 0);
        if (client.level == null || viewer == null
            || !jonesmod$clearRay(client, viewer, camera.pos, origin.add(0, state.eyeHeight, 0))
            || !jonesmod$clearRay(client, viewer, camera.pos, anchor)) {
            return;
        }

        JonesModClient.instance().renderer().submit(client, track, attachment, pose, collector, camera, nameOffset);
    }

    @Unique
    private static boolean jonesmod$clearRay(Minecraft client, Entity viewer, Vec3 start, Vec3 end) {
        var context = new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer);
        return client.level.clip(context).getType() == HitResult.Type.MISS;
    }
}
