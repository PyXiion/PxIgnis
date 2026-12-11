package ru.pyxiion.ignis

import com.mojang.authlib.GameProfile
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.PacketUtils
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket
import net.minecraft.network.protocol.common.ServerboundPongPacket
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundInteractPacket
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.network.ConfigurationTask
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl
import net.minecraft.network.chat.PlayerChatMessage
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.phys.BlockHitResult
import org.bukkit.craftbukkit.inventory.CraftItemStack
import java.util.concurrent.CompletableFuture
import net.minecraft.server.network.ServerGamePacketListenerImpl
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.context.BlockPlaceContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import ru.pyxiion.ignis.api.ConnectGates
import ru.pyxiion.ignis.api.manager.DisplayManager
import ru.pyxiion.ignis.api.manager.RegionManager
import ru.pyxiion.ignis.events.GameEvents
import java.util.Queue
import java.util.WeakHashMap
import java.util.function.BiFunction

internal class PaperEventHooks {
    private val positions = WeakHashMap<Entity, Vec3>()
    private val handler = BiFunction<String, Array<Any?>, Any?> { name, args ->
        when (name) {
            "block.place" -> {
                val context = args[0] as BlockPlaceContext
                val player = context.player as? ServerPlayer
                val state = args[1] as BlockState
                player == null || GameEvents.placeBlock(player, context.clickedPos,
                    BuiltInRegistries.BLOCK.getKey(state.block).toString())
            }
            "entity.tick" -> {
                val entity = args[0] as Entity
                if (!entity.level().isClientSide) {
                    if (entity !is ServerPlayer && !RegionManager.hasRegions) {
                        positions.remove(entity)
                    } else {
                        val pos = entity.position()
                        val from = positions.put(entity, pos)
                        if (from != null && from != pos) {
                            RegionManager.onEntityMoved(entity, from, pos)
                            if (entity is ServerPlayer) GameEvents.move(entity, from, pos)
                        }
                    }
                }
                null
            }
            "player.login" -> GameEvents.login(args[0] as ServerPlayer)
            "player.respawn" -> {
                PxIgnis.respawn(args[0] as ServerPlayer, args[1] as Boolean)
                null
            }
            "player.chat" -> {
                val player = args[0] as ServerPlayer
                val message = (args[1] as PlayerChatMessage).signedBody().content()
                val server = player.level().server
                if (server.isSameThread) GameEvents.chat(player, message) else {
                    val result = CompletableFuture<Boolean>()
                    server.execute { try { result.complete(GameEvents.chat(player, message)) }
                        catch (e: Throwable) { result.completeExceptionally(e) } }
                    result.get()
                }
            }
            "player.use_item" -> {
                val player = args[0] as ServerPlayer
                val allowed = GameEvents.useItem(player, args[2] as InteractionHand)
                if (!allowed) { player.inventoryMenu.sendAllDataToRemote(); player.containerMenu.sendAllDataToRemote() }
                allowed
            }
            "block.use" -> {
                val player = args[0] as ServerPlayer
                val world = args[1] as ServerLevel
                val pos = (args[3] as BlockHitResult).blockPos
                val allowed = GameEvents.useBlock(player, args[2] as InteractionHand, pos,
                    BuiltInRegistries.BLOCK.getKey(world.getBlockState(pos).block).toString())
                if (!allowed) { player.inventoryMenu.sendAllDataToRemote(); player.containerMenu.sendAllDataToRemote() }
                allowed
            }
            "player.attack" -> {
                val player = args[0] as? ServerPlayer
                player == null || GameEvents.attack(player, args[1] as Entity)
            }
            "player.interact" -> GameEvents.interact(args[0] as ServerPlayer, args[1] as Entity, args[2] as InteractionHand)
            "entity.hurt" -> GameEvents.hurt(args[0] as LivingEntity, args[2] as DamageSource, args[3] as Float)
            "entity.death" -> {
                val entity = args[0] as LivingEntity
                val source = args[2] as DamageSource
                val amount = args[3] as Float
                val allowed = GameEvents.death(entity, source, amount)
                if (allowed && PxIgnis.runtimeOrNull != null) RegionManager.onEntityDeath(entity, source.msgId, amount.toDouble())
                allowed
            }
            "entity.damaged" -> {
                GameEvents.damaged(args[0] as LivingEntity, args[1] as DamageSource, args[2] as Float, args[3] as Boolean)
                null
            }
            "player.kill" -> {
                val player = args[0] as? ServerPlayer
                if (player != null) GameEvents.kill(player, args[1] as Entity, args[2] as DamageSource)
                null
            }
            "entity.drops" -> if (PxIgnis.runtimeOrNull?.eventManager?.hasHandlers("entity.drops") != true) null else {
                val entity = args[0] as LivingEntity
                val level = args[1] as ServerLevel
                val source = args[2] as DamageSource
                if (entity is ServerPlayer) {
                    // Fabric defers a player's inventory drop, so the event shows an empty list; spawn only what
                    // the handlers add. Cancelling still clears the inventory drop, as on Fabric.
                    val outcome = GameEvents.drops(entity, level, source, emptyList())
                    if (outcome == null) false else {
                        outcome.items.forEach { entity.spawnAtLocation(level, it) }
                        outcome.xp
                    }
                } else {
                    @Suppress("UNCHECKED_CAST")
                    val drops = args[3] as MutableList<Entity.DefaultDrop>
                    val originals = drops.toList()
                    val stacks = originals.map { CraftItemStack.asNMSCopy(it.stack()) }
                    val outcome = GameEvents.drops(entity, level, source, stacks)
                    if (outcome == null) false else {
                        val available = originals.zip(stacks).toMutableList()
                        drops.clear()
                        val spawn = java.util.function.Consumer<ItemStack> { entity.spawnAtLocation(level, it) }
                        outcome.items.forEach { stack ->
                            val index = available.indexOfFirst { ItemStack.isSameItemSameComponents(it.second, stack) }
                            val consumer = if (index >= 0) available.removeAt(index).first.dropConsumer() ?: spawn
                                else spawn
                            drops.add(Entity.DefaultDrop(stack, consumer))
                        }
                        outcome.xp
                    }
                }
            }
            "player.swap_hands" -> GameEvents.swapHands(args[0] as ServerPlayer)
            "player.held_slot" -> GameEvents.heldSlot(args[0] as ServerPlayer, args[1] as Int, args[2] as Int)
            "player.drop" -> GameEvents.drop(args[0] as ServerPlayer, args[1] as ItemStack, args[2] as Int)
            "player.consume" -> GameEvents.consume(args[0] as ServerPlayer, args[1] as ItemStack)
            "player.pickup" -> GameEvents.pickup(args[0] as ServerPlayer, args[1] as ItemStack)
            "player.container_click" -> PxIgnis.runtimeOrNull?.containers?.shouldAllowClick(
                args[0] as AbstractContainerMenu, args[2] as Int, args[3] as Int,
                args[4] as Enum<*>, args[1] as ServerPlayer) ?: true
            "container.close" -> {
                PxIgnis.runtimeOrNull?.containers?.onScreenClosed(args[0] as AbstractContainerMenu)
                null
            }
            "player.custom_click" -> {
                val packet = args[1] as ServerboundCustomClickActionPacket
                when (val listener = args[0]) {
                    is ServerGamePacketListenerImpl ->
                        if (listener.player.level().server.isSameThread) {
                            GameEvents.customClick(listener.player, packet.id(), packet.payload().orElse(null))
                        }
                    is ServerConfigurationPacketListenerImpl -> {
                        // A pre-join dialog click: routed by the configuration listener, never by UUID.
                        val server = PxIgnis.runtimeOrNull?.server
                        if (server != null && server.isSameThread) {
                            ConnectGates.onClick(listener, packet.id(), packet.payload().orElse(null))
                        }
                    }
                }
                null
            }
            "player.connect" -> {
                @Suppress("UNCHECKED_CAST")
                val tasks = args[2] as Queue<ConfigurationTask>
                val language = args[4] as String
                ConnectGates.appendTask(
                    args[0] as ServerConfigurationPacketListenerImpl,
                    args[1] as MinecraftServer,
                    tasks,
                    args[3] as GameProfile,
                ) { language }
                null
            }
            "player.connect_disconnect" -> {
                ConnectGates.drop(args[0] as ServerConfigurationPacketListenerImpl, args[1] as MinecraftServer)
                null
            }
            "player.config_pong" -> {
                val listener = args[0] as? ServerConfigurationPacketListenerImpl
                if (listener != null) {
                    ConnectGates.onPong(listener, args[1] as MinecraftServer,
                        (args[2] as ServerboundPongPacket).id)
                }
                null
            }
            "display.interact" -> {
                val listener = args[0] as ServerGamePacketListenerImpl
                val packet = args[1] as ServerboundInteractPacket
                if (!DisplayManager.isVirtual(packet.entityId())) null else {
                    // Network thread: requeues the packet and throws. The second, server-thread pass
                    // reaches the click dispatch below.
                    PacketUtils.ensureRunningOnSameThread(packet, listener, listener.player.level())
                    DisplayManager.onInteract(listener.player, packet.entityId(), packet.hand())
                    false
                }
            }
            "display.attack" -> {
                val listener = args[0] as ServerGamePacketListenerImpl
                val packet = args[1] as ServerboundAttackPacket
                if (!DisplayManager.isVirtual(packet.entityId())) null else {
                    PacketUtils.ensureRunningOnSameThread(packet, listener, listener.player.level())
                    DisplayManager.onInteract(listener.player, packet.entityId(), null)
                    false
                }
            }
            "display.passengers" -> {
                val vehicle = args[0] as Int
                val current = args[1] as IntArray
                DisplayManager.passengerIds(vehicle)?.let { current + it }
            }
            else -> null
        }
    }
    private val bridge = Class.forName("ru.pyxiion.ignis.paperhook.HookAgent", true, ClassLoader.getSystemClassLoader())

    fun install() {
        bridge.getMethod("install", BiFunction::class.java).invoke(null, handler)
    }

    fun uninstall() {
        bridge.getMethod("uninstall", BiFunction::class.java).invoke(null, handler)
        positions.clear()
    }
}
