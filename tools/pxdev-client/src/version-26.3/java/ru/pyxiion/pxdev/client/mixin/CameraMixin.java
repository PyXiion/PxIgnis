package ru.pyxiion.pxdev.client.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.pyxiion.pxdev.client.PxdevClient;
import ru.pyxiion.pxdev.client.ViewCapture;

/** Applies a free-camera viewpoint after the vanilla camera update for the frame (26.3). */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "update(Lnet/minecraft/client/DeltaTracker;)V", at = @At("RETURN"))
    private void pxdev$applyFreeCamera(DeltaTracker tracker, CallbackInfo callback) {
        ViewCapture.View view = ViewCapture.view();
        if (view == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || !PxdevClient.isMainCamera(minecraft, (Camera) (Object) this)) {
            return;
        }
        setPosition(view.x(), view.y(), view.z());
        setRotation(view.yaw(), view.pitch());
        ViewCapture.noteCameraApplied();
    }
}
