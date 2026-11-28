package ru.pyxiion.pxdev.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;

import java.util.concurrent.CompletableFuture;

/**
 * One free-camera frame. The camera mixin applies the requested position and rotation while a capture is armed;
 * the game-renderer mixin takes the framebuffer at the end of the first frame that used it and restores the live
 * camera and HUD state. The player entity, its pose and its aim are never modified.
 */
public final class ViewCapture {
    private static Pending pending;
    private static volatile View active;
    private static long frames;
    private static volatile boolean ready;

    /** Whether at least one real frame reached the game renderer. */
    public static boolean ready() {
        return ready;
    }

    public static View view() {
        return active;
    }

    /**
     * Arms the next frame. Called on the game thread. A previous capture must have completed or been cancelled.
     */
    static CompletableFuture<NativeImage> arm(Minecraft minecraft, View view) {
        if (pending != null) {
            throw Reject.rejected("another free-camera capture is running");
        }
        Pending state = new Pending(view, Compat.hudHidden(minecraft), new CompletableFuture<>());
        pending = state;
        Compat.setHudHidden(minecraft, true);
        active = view;
        return state.future;
    }

    /** Called by the camera mixin on the game thread after it applied the view to the main camera. */
    public static void noteCameraApplied() {
        Pending state = pending;
        if (state != null && state.appliedAt <= frames) {
            state.appliedAt = frames + 1;
        }
    }

    /** Called by the game-renderer mixin at the end of every rendered frame, on the game thread. */
    public static void onFrame(Minecraft minecraft) {
        frames++;
        if (minecraft.isGameLoadFinished() && Compat.clientReady(minecraft)
                && Compat.overlay(minecraft) == null) {
            ready = true;
        }
        Pending state = pending;
        if (state == null || state.appliedAt != frames) {
            return;
        }
        pending = null;
        active = null;
        Compat.setHudHidden(minecraft, state.hudHidden);
        try {
            Compat.capture(minecraft, state.future::complete);
        } catch (Throwable error) {
            state.future.completeExceptionally(error);
        }
    }

    /** Drops an armed capture and restores the HUD. Called on the game thread. */
    static void cancel(Minecraft minecraft) {
        Pending state = pending;
        if (state == null) {
            return;
        }
        pending = null;
        active = null;
        Compat.setHudHidden(minecraft, state.hudHidden);
        state.future.completeExceptionally(new IllegalStateException("free-camera capture cancelled"));
    }

    public record View(double x, double y, double z, float yaw, float pitch) {}

    private static final class Pending {
        final View view;
        final boolean hudHidden;
        final CompletableFuture<NativeImage> future;
        long appliedAt;

        Pending(View view, boolean hudHidden, CompletableFuture<NativeImage> future) {
            this.view = view;
            this.hudHidden = hudHidden;
            this.future = future;
        }
    }

    private ViewCapture() {}
}
