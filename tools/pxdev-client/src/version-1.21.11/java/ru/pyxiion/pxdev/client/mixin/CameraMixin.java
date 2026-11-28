package ru.pyxiion.pxdev.client.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.pyxiion.pxdev.client.PxdevClient;
import ru.pyxiion.pxdev.client.ViewCapture;

/** Applies a free-camera viewpoint after the vanilla camera is set up for the frame (1.21.11). */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Inject(
            method = "setup(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;ZZF)V",
            at = @At("RETURN"))
    private void pxdev$applyFreeCamera(Level level, Entity entity, boolean detached, boolean mirror,
                                       float partialTick, CallbackInfo callback) {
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
