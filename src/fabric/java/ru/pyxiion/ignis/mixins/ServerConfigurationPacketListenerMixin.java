package ru.pyxiion.ignis.mixins;

import com.mojang.authlib.GameProfile;
import java.util.Queue;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.pyxiion.ignis.api.ConnectGates;

@Mixin(ServerConfigurationPacketListenerImpl.class)
public abstract class ServerConfigurationPacketListenerMixin extends ServerCommonPacketListenerImpl {

    protected ServerConfigurationPacketListenerMixin(MinecraftServer server, Connection connection, CommonListenerCookie cookie) {
        super(server, connection, cookie);
    }

    @Shadow
    private Queue<ConfigurationTask> configurationTasks;

    @Shadow
    private ClientInformation clientInformation;

    @Shadow
    protected abstract GameProfile playerProfile();

    // player.connect — one gate task at the end of the optional tasks, ahead of spawn preparation.
    @Inject(method = "addOptionalTasks", at = @At("TAIL"))
    private void pxrp$addConnectTask(CallbackInfo ci) {
        ConnectGates.appendTask(
            (ServerConfigurationPacketListenerImpl) (Object) this,
            server,
            configurationTasks,
            playerProfile(),
            () -> clientInformation.language());
    }

    @Inject(method = "onDisconnect", at = @At("HEAD"))
    private void pxrp$onDisconnect(DisconnectionDetails details, CallbackInfo ci) {
        ConnectGates.drop((ServerConfigurationPacketListenerImpl) (Object) this, server);
    }
}
