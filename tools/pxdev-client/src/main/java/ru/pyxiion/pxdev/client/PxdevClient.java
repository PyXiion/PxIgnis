package ru.pyxiion.pxdev.client;

import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Client entrypoint: registers the game hooks and starts the private socket when the environment names it. */
public final class PxdevClient implements ClientModInitializer {
    static final Logger LOGGER = LoggerFactory.getLogger("pxdev-client");

    private static volatile Bridge bridge;

    @Override
    public void onInitializeClient() {
        Bridge instance = new Bridge();
        bridge = instance;
        instance.register();
        instance.start();
    }

    /** Called by the disconnect-screen mixin; the bridge can be absent only before client init. */
    public static void noteDisconnectScreen(String reason) {
        Bridge instance = bridge;
        if (instance != null) instance.onDisconnectScreen(reason);
    }

    /** Called by the camera mixins: the free-camera capture applies only to the main camera. */
    public static boolean isMainCamera(Minecraft minecraft, Camera camera) {
        return Compat.isMainCamera(minecraft, camera);
    }
}
