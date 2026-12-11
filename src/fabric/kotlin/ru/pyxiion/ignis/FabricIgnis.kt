package ru.pyxiion.ignis

import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.*
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionResult
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import ru.pyxiion.ignis.api.PlayerMoveDispatcher
import ru.pyxiion.ignis.api.manager.BossBarManager
import ru.pyxiion.ignis.api.manager.DisplayManager
import ru.pyxiion.ignis.api.manager.HologramManager
import ru.pyxiion.ignis.api.manager.MobAIManager
import ru.pyxiion.ignis.api.manager.RegionManager
import ru.pyxiion.ignis.api.manager.ActionBarManager
import ru.pyxiion.ignis.api.manager.SidebarManager
import ru.pyxiion.ignis.api.util.Reactive
import ru.pyxiion.ignis.commands.IgnisCommand
import ru.pyxiion.ignis.events.GameEvents
import ru.pyxiion.ignis.pxdev.Workbench
import ru.pyxiion.ignis.runtime.Diagnostics
import ru.pyxiion.ignis.runtime.EditorSupport
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.ignis.runtime.ScriptWatchdog

class FabricIgnis : ModInitializer {
    override fun onInitialize() {
        PxIgnis.initialize(FabricPlatform)
        ServerLifecycleEvents.SERVER_STARTED.register { server ->
            val types = FabricLoader.getInstance().getModContainer(PxIgnis.MOD_ID)
                .flatMap { it.findPath("lua-types") }.orElse(null)
            PxIgnis.started(server, types)
        }
        ServerLifecycleEvents.SERVER_STOPPING.register { PxIgnis.stopping() }
        ServerLifecycleEvents.SERVER_STOPPED.register { server ->
            ru.pyxiion.ignis.api.RuntimeWorlds.stopped(server)
            PxIgnis.stopped()
        }
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register { _, _, success -> if (success) PxIgnis.reloaded() }
        ServerTickEvents.END_SERVER_TICK.register(ru.pyxiion.ignis.api.RuntimeWorlds::sweep)
        ServerTickEvents.END_SERVER_TICK.register(PxIgnis::tick)
        ServerEntityEvents.ENTITY_LOAD.register(PxIgnis::entityLoad)
        ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ -> PxIgnis.entityUnload(entity) }
        ServerPlayConnectionEvents.INIT.register { handler, _ ->
            GameEvents.login(handler.player)?.let { handler.disconnect(Component.literal(it)) }
        }
        ServerPlayerEvents.JOIN.register(PxIgnis::join)
        ServerPlayerEvents.AFTER_RESPAWN.register { _, player, alive -> PxIgnis.respawn(player, alive) }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, server -> PxIgnis.leave(server, handler.player) }
        ServerLivingEntityEvents.ALLOW_DEATH.register { entity, source, amount ->
            if (!GameEvents.death(entity, source, amount)) return@register false
            if (PxIgnis.runtimeOrNull != null) RegionManager.onEntityDeath(entity, source.msgId, amount.toDouble())
            true
        }

        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register(fun(message, sender, networkHandler): Boolean {
            return GameEvents.chat(sender, message.signedBody.content)
        })

        PlayerBlockBreakEvents.BEFORE.register { world, player, pos, state, _ ->
            if (player !is ServerPlayer) return@register true
            GameEvents.breakBlock(player, pos, BuiltInRegistries.BLOCK.getKey(state.block).toString())
        }

        UseBlockCallback.EVENT.register { player, world, hand, hit ->
            if (player is ServerPlayer && !world.isClientSide && !GameEvents.useBlock(
                    player, hand, hit.blockPos, BuiltInRegistries.BLOCK.getKey(world.getBlockState(hit.blockPos).block).toString())) {
                player.inventoryMenu.sendAllDataToRemote()
                player.containerMenu.sendAllDataToRemote()
                return@register InteractionResult.FAIL
            }
            InteractionResult.PASS
        }

        UseItemCallback.EVENT.register { player, world, hand ->
            if (player is ServerPlayer && !world.isClientSide && !GameEvents.useItem(player, hand)) {
                // The client has already predicted the use (a thrown potion or snowball shrinks its stack), and the
                // server stack never changed, so no slot update would follow: resend the inventory.
                player.inventoryMenu.sendAllDataToRemote()
                player.containerMenu.sendAllDataToRemote()
                return@register InteractionResult.FAIL
            }
            InteractionResult.PASS
        }

        AttackEntityCallback.EVENT.register { player, world, hand, entity, hitResult ->
            if (player is ServerPlayer && !world.isClientSide && !GameEvents.attack(player, entity)) {
                return@register InteractionResult.FAIL
            }
            InteractionResult.PASS
        }

        UseEntityCallback.EVENT.register { player, world, hand, entity, hitResult ->
            if (player is ServerPlayer && !world.isClientSide && !GameEvents.interact(player, entity, hand)) {
                return@register InteractionResult.FAIL
            }
            InteractionResult.PASS
        }

        ServerLivingEntityEvents.AFTER_DAMAGE.register { entity, source, _, damageTaken, blocked ->
            GameEvents.damaged(entity, source, damageTaken, blocked)
        }

        ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register { world, entity, killedEntity, damageSource ->
            if (entity is ServerPlayer) GameEvents.kill(entity, killedEntity, damageSource)
        }

        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ -> IgnisCommand.register(dispatcher) }
    }
}
