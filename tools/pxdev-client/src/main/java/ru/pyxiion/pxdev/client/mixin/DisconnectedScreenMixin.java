package ru.pyxiion.pxdev.client.mixin;

import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.pyxiion.pxdev.client.PxdevClient;

/** Records the reason shown on the disconnect screen, including login failures and kicks. */
@Mixin(DisconnectedScreen.class)
public abstract class DisconnectedScreenMixin {
    @Inject(
            method = "<init>(Lnet/minecraft/client/gui/screens/Screen;Lnet/minecraft/network/chat/Component;"
                    + "Lnet/minecraft/network/DisconnectionDetails;Lnet/minecraft/network/chat/Component;)V",
            at = @At("RETURN"))
    private void pxdev$noteDisconnectReason(Screen parent, Component title, DisconnectionDetails details,
                                            Component buttonText, CallbackInfo callback) {
        if (details != null) {
            PxdevClient.noteDisconnectScreen(details.reason().getString());
        }
    }
}
