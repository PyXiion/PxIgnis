package ru.pyxiion.ignis

import net.minecraft.server.level.ServerPlayer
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
import ru.pyxiion.ignis.events.GameEvents
import ru.pyxiion.ignis.pxdev.Workbench
import ru.pyxiion.ignis.runtime.Diagnostics
import ru.pyxiion.ignis.runtime.EditorSupport
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.ignis.runtime.ScriptWatchdog
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Mob
import java.nio.file.Path

object PxIgnis {
    const val MOD_ID = "pxignis"
    private const val AUTOSAVE_TICKS = 6000
    @JvmField val logger: Logger = LoggerFactory.getLogger(MOD_ID)
    @JvmStatic @Volatile var runtimeOrNull: IgnisRuntime? = null
        private set
    private var workbench: Workbench? = null

    fun initialize(host: IgnisPlatform) {
        Platform.host = host
        workbench = Workbench.start()
        Diagnostics.record("info", "startup", "PxIgnis initializing (" + host.javaClass.simpleName + ")")
    }

    fun started(server: MinecraftServer, bundledTypes: Path?) {
        ScriptWatchdog.serverThread = Thread.currentThread()
        Diagnostics.record("info", "startup", "Minecraft server started")
        val rt = try {
            EditorSupport.install(
                Platform.host.configDir.resolve("ignis"),
                bundledTypes,
            )
            IgnisRuntime(server, workbench)
        } catch (e: Throwable) {
            logger.error("Ошибка при запуске PxIgnis: ${e.message}", e)
            Diagnostics.record("error", "startup", "PxIgnis failed to start: ${e.message ?: e.javaClass.simpleName}")
            return
        }
        runtimeOrNull = rt
        workbench?.attach(rt)
        PlayerMoveDispatcher.handler = { player, from, to -> GameEvents.move(player, from, to) }
        // Ошибка скрипта не должна лишать сервер рантайма и `/ignis reload`.
        try {
            rt.reload()
            rt.eventManager.fire("server_start")
        } catch (e: Throwable) {
            logger.error("Ошибка при запуске скриптов PxIgnis: ${e.message}", e)
            Diagnostics.record("error", "startup", "initial script load failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun stopping() {
        workbench?.onShutdown()
        runtimeOrNull?.shutdown()
    }

    fun stopped() {
        PlayerMoveDispatcher.handler = null
        runtimeOrNull = null
        workbench?.detach()
    }

    fun reloaded() {
        val rt = runtimeOrNull ?: return
        try {
            rt.reload()
        } catch (e: Throwable) {
            logger.error("Ошибка при перезагрузке скриптов PxIgnis: ${e.message}", e)
        }
    }

    fun tick(server: MinecraftServer) {
        // Each stage on its own: one that throws must not silently stop the stages after it, every tick.
        fun stage(name: String, f: () -> Unit) {
            try {
                f()
            } catch (e: Throwable) {
                ScriptErrors.error("server tick: $name", e)
            }
        }
        stage("holograms") { HologramManager.tick() }
        val rt = runtimeOrNull
        if (rt != null) {
            // After the scheduler, so a coroutine whose sleep ends this tick resumes this tick.
            stage("scheduler") { rt.scheduler.tick() }
            stage("async") { rt.api.asyncLib.drain() }
            stage("tick event") { rt.eventManager.fire("tick") }
            stage("event bus") { rt.eventManager.tick() }
            stage("regions") { RegionManager.tick() }
            stage("bindings") { Reactive.sweep(); ActionBarManager.tick(server) }
            if (server.tickCount % AUTOSAVE_TICKS == 0) stage("autosave") { rt.storage.saveAll() }
        }
        // Last: display changes made by this tick's scripts go out in this tick's batch.
        stage("displays") { DisplayManager.tick() }
    }

    fun entityLoad(entity: Entity, world: ServerLevel) {
        // До создания рантайма держателей голограмм нет, поэтому оставшиеся с прошлого запуска удаляются здесь.
        HologramManager.onEntityLoad(entity)
        if (runtimeOrNull == null || entity.isRemoved) return
        MobAIManager.onEntityLoad(entity, world)
        RegionManager.onEntityChunkLoad(entity)
        GameEvents.spawn(entity)
    }

    fun entityUnload(entity: Entity) {
        if (runtimeOrNull == null) return
        RegionManager.onEntityChunkUnload(entity)
        if (entity is Mob) MobAIManager.onEntityRemove(entity)
        GameEvents.despawn(entity)
    }

    fun join(player: ServerPlayer) {
        DisplayManager.requestRecheck()
        workbench?.updatePlayers()
        GameEvents.join(player)
    }

    fun respawn(player: ServerPlayer, alive: Boolean) {
        DisplayManager.requestRecheck()
        workbench?.updatePlayers()
        GameEvents.respawn(player, alive)
    }

    fun leave(server: MinecraftServer, player: ServerPlayer) {
        server.execute { workbench?.updatePlayers() }
        val rt = runtimeOrNull ?: return
        rt.containers.closeAll(player)
        GameEvents.leave(player)
        rt.storage.removePlayerData(player.uuid.toString())
        SidebarManager.removeForPlayer(player)
        Reactive.release(player.uuid)
        ActionBarManager.clear(player.uuid)
        BossBarManager.onPlayerLeft(player)
    }
}
