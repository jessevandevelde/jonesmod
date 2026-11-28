package dev.jesse.jonesmod.mixin;

import dev.jesse.jonesmod.JonesModClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
abstract class ActionBarMixin {
    @Inject(method = "setOverlayMessage", at = @At("HEAD"))
    private void jonesmod$readActionBar(Component message, boolean animateColor, CallbackInfo callback) {
        var mod = JonesModClient.instance();
        if (mod != null) {
            mod.dungeonMap().onActionBar(Minecraft.getInstance(), message);
        }
    }
}
