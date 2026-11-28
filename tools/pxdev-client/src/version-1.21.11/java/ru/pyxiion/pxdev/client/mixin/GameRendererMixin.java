package ru.pyxiion.pxdev.client.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.pyxiion.pxdev.client.ViewCapture;

/** Counts completed frames and takes a free-camera capture at the frame boundary (1.21.11). */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("RETURN"))
    private void pxdev$frameRendered(DeltaTracker tracker, boolean renderLevel, CallbackInfo callback) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null) {
            ViewCapture.onFrame(minecraft);
        }
    }
}
