package ru.pyxiion.ignis.mixins;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.pyxiion.ignis.Compat;
import ru.pyxiion.ignis.events.GameEvents;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerPlayNetworkHandlerMixin {

    @Shadow
    public ServerPlayer player;

    // player.drop — intercept DROP_ITEM / DROP_ALL_ITEMS (hotbar Q)
    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void pxrp$onDropItem(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        var action = packet.getAction();
        if (action == ServerboundPlayerActionPacket.Action.DROP_ITEM
            || action == ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS) {

            ItemStack mainStack = player.getMainHandItem();
            if (mainStack.isEmpty()) return;

            int count = action == ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS
                ? mainStack.getCount() : 1;

            if (fireDropEvent(mainStack, count)) {
                ci.cancel();
                var inventory = player.getInventory();
                var stack = inventory.getSelectedItem().copy();
                var handler = player.containerMenu;
                player.connection.send(
                    new ClientboundContainerSetSlotPacket(
                        handler.containerId, handler.incrementStateId(), 36 + inventory.getSelectedSlot(), stack
                    )
                );
            }
        }
    }

    // player.drop — intercept THROW + PICKUP(outside) from inventory (inventory Q)
    @Inject(method = "handleContainerClick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;getStateId()I"), cancellable = true)
    private void pxrp$onClickSlotDrop(ServerboundContainerClickPacket packet, CallbackInfo ci) {
        var handler = player.containerMenu;
        int syncSlot;

        if (Compat.INSTANCE.isThrowClick(packet)) {
            int slot = packet.slotNum();
            if (slot == -1) {
                syncSlot = -1;
            } else {
                if (slot < 0 || slot >= handler.slots.size()) return;
                if (handler.getSlot(slot).getItem().isEmpty()) return;
                syncSlot = slot;
            }
        } else if (Compat.INSTANCE.isOutsideClick(packet)) {
            syncSlot = -1;
        } else {
            return;
        }

        ItemStack dropStack = syncSlot == -1
            ? handler.getCarried()
            : handler.getSlot(syncSlot).getItem();
        if (dropStack.isEmpty()) return;
        int count = packet.buttonNum() == 1 ? dropStack.getCount() : 1;

            if (fireDropEvent(dropStack, count)) {
                ci.cancel();
                if (syncSlot == -1) {
                    player.connection.send(
                        new ClientboundSetCursorItemPacket(handler.getCarried().copy())
                    );
                } else {
                    player.connection.send(
                        new ClientboundContainerSetSlotPacket(handler.containerId, handler.incrementStateId(), syncSlot, handler.getSlot(syncSlot).getItem().copy())
                    );
                }
            }
    }

    // player.swap_hands — intercept SWAP_ITEM_WITH_OFFHAND (F). Runs after vanilla's idle-timer reset, so a cancelled
    // press still counts as activity. Spectators cannot swap and raise no event.
    @Inject(
        method = "handlePlayerAction",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;resetLastActionTime()V", shift = At.Shift.AFTER),
        cancellable = true
    )
    private void pxrp$onSwapHands(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        if (packet.getAction() != ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) return;
        if (player.isSpectator()) return;
        if (!GameEvents.swapHands(player)) ci.cancel();
    }

    // player.held_slot — intercept SET_CARRIED_ITEM (number keys, wheel) once the packet runs on the server thread and
    // before vanilla changes the slot. A cancelled change keeps the held slot and sends it back to the client.
    @Inject(
        method = "handleSetCarriedItem",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V", shift = At.Shift.AFTER),
        cancellable = true
    )
    private void pxrp$onHeldSlot(ServerboundSetCarriedItemPacket packet, CallbackInfo ci) {
        int to = packet.getSlot();
        int from = player.getInventory().getSelectedSlot();
        if (to == from || to < 0 || to >= Inventory.getSelectionSize()) return;
        if (!GameEvents.heldSlot(player, from, to)) {
            ci.cancel();
            player.connection.send(new ClientboundSetHeldSlotPacket(from));
        }
    }

    @Unique
    private boolean fireDropEvent(ItemStack stack, int count) {
        return !GameEvents.drop(player, stack, count);
    }
}
