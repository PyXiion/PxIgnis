package ru.pyxiion.pxdev.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.pyxiion.pxdev.client.ViewCapture;

/** Counts completed frames and takes a free-camera capture at the frame boundary (26.3). */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "render()V", at = @At("RETURN"))
    private void pxdev$frameRendered(CallbackInfo callback) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null) {
            ViewCapture.onFrame(minecraft);
        }
    }
}
