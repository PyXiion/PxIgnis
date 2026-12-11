package ru.pyxiion.ignis.api

import com.mojang.authlib.GameProfile
import net.minecraft.core.Holder
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket
import net.minecraft.network.protocol.common.ClientboundPingPacket
import net.minecraft.network.protocol.common.ClientboundShowDialogPacket
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.network.ConfigurationTask
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaFunction
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.LuaThread
import ru.pyxiion.luanova.vm2.Varargs
import ru.pyxiion.ignis.PxIgnis
import ru.pyxiion.ignis.api.wrapper.ConnectionWrap
import ru.pyxiion.ignis.events.GameEvents
import ru.pyxiion.ignis.resumeOrThrow
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.ignis.storage.StorageManager
import java.util.IdentityHashMap
import java.util.Queue
import java.util.UUID
import java.util.concurrent.ThreadLocalRandom
import java.util.function.Consumer
import java.util.function.Supplier

/**
 * The pure part of a connection gate: whether configuration is still held, and its deadline.
 * The deadline starts when the first dialog is sent and covers the whole flow: follow-ups do not move it.
 */
class ConnectGateState {
    var finished = false
    var disconnected = false
    var active = false
    var deadlineMillis = Long.MAX_VALUE

    fun activate(nowMillis: Long) {
        if (active) return
        active = true
        deadlineMillis = nowMillis + TIMEOUT_MS
    }

    fun expired(nowMillis: Long): Boolean = active && nowMillis >= deadlineMillis

    companion object {
        const val TIMEOUT_MS = 120_000L
    }
}

/** One connecting client, held before it has a player: its configuration listener, profile and gate state. */
class ConnectGate(
    val listener: ServerConfigurationPacketListenerImpl,
    val server: MinecraftServer,
    profile: GameProfile,
    internal val localeProvider: Supplier<String>,
) {
    val uuid: UUID = profile.id()
    val name: String = profile.name()
    val state = ConnectGateState()
    var locale: String = "en_us"
    var wrapper: LuaTable? = null
    var generation: Long = 0
    var storage: StorageManager? = null
    var pendingKick: PendingKick? = null
}

data class PendingKick(val reason: String, val pingId: Int, val deadlineMillis: Long)

/** The configuration task of [ConnectGate]: dispatch `player.connect`, then hold configuration while a dialog is up. */
class ConnectTask(private val gate: ConnectGate) : ConfigurationTask {
    override fun start(connection: Consumer<Packet<*>>) {
        gate.server.execute {
            try {
                ConnectGates.start(gate)
            } catch (e: Exception) {
                ConnectGates.fail(gate, e)
            }
        }
    }

    override fun tick(): Boolean = ConnectGates.tick(gate)

    override fun type(): ConfigurationTask.Type = TYPE

    companion object {
        val TYPE = ConfigurationTask.Type("pxignis_connect")
    }
}

/**
 * Gates keyed by the configuration listener itself, never by UUID: a reconnect with the same UUID is a
 * different listener and cannot act on an earlier screen. The map is confined to the server thread.
 */
object ConnectGates {
    /** Raw-set on the connection wrapper once the gate has ended; `core:dialog` reads it to refuse a late selection. */
    const val DISCONNECTED_FLAG = "__pxrp_disconnected"

    private const val DEFAULT_CANCEL_REASON = "You are not allowed to join this server"
    private const val ERROR_REASON = "Dialog error."
    private const val TIMEOUT_REASON = "Dialog timed out."
    private const val RELOAD_REASON = "Server reloading."
    private const val CLEAR_TIMEOUT_MS = 2_000L

    private val gates = IdentityHashMap<ServerConfigurationPacketListenerImpl, ConnectGate>()

    /** Appends before vanilla queues spawn preparation. Script state is read when the task starts. */
    @JvmStatic
    fun appendTask(
        listener: ServerConfigurationPacketListenerImpl,
        server: MinecraftServer,
        queue: Queue<ConfigurationTask>,
        profile: GameProfile,
        locale: Supplier<String>,
    ) {
        queue.add(ConnectTask(ConnectGate(listener, server, profile, locale)))
    }

    /** The client is gone: forget the gate. The wrapper flag for the Lua library is set on the server thread. */
    @JvmStatic
    fun drop(listener: ServerConfigurationPacketListenerImpl, server: MinecraftServer) {
        server.execute {
            val gate = gates[listener] ?: return@execute
            gate.state.disconnected = true
            finishGate(gate)
        }
    }

    fun kick(gate: ConnectGate, reason: String) {
        if (!gate.state.finished) disconnectGate(gate, reason)
    }

    internal fun fail(gate: ConnectGate, error: Exception) {
        ScriptErrors.error("player.connect", error)
        disconnectGate(gate, ERROR_REASON)
    }

    internal fun start(gate: ConnectGate) {
        val rt = PxIgnis.runtimeOrNull
        if (!gate.listener.isAcceptingMessages || rt == null || !rt.eventManager.hasHandlers("player.connect")) {
            finishGate(gate)
            return
        }
        gates[gate.listener] = gate
        gate.generation = rt.stateGeneration
        gate.locale = gate.localeProvider.get().ifBlank { "en_us" }
        val data = rt.storage.retainPlayerData(gate.uuid.toString())
        gate.storage = rt.storage
        val wrapper = ConnectionWrap.wrap(gate, data)
        gate.wrapper = wrapper

        val result = GameEvents.connect(gate)
        if (result.cancelled) {
            // Cancellation wins over a dialog selected during dispatch: nothing was sent yet.
            disconnectGate(gate, result.reason ?: DEFAULT_CANCEL_REASON)
            return
        }
        if (gate.state.disconnected) {
            finishGate(gate)
            return
        }

        val selected = try {
            callDialogFunction(rt.luaStateOrNull, "_connectSelected", LuaValue.varargsOf(arrayOf(wrapper)))
        } catch (e: Exception) {
            ScriptErrors.error("player.connect", e)
            disconnectGate(gate, ERROR_REASON)
            return
        }
        val json = selected?.arg1()
        if (json == null || json.isnil()) {
            finishGate(gate)
            return
        }
        if (!json.istable()) {
            ScriptErrors.error("player.connect", LuaError("core:dialog selected a dialog that is not a table"))
            disconnectGate(gate, ERROR_REASON)
            return
        }
        if (sendDialog(gate, json.checktable())) {
            gate.state.activate(monotonicMillis())
        }
    }

    internal fun tick(gate: ConnectGate): Boolean {
        if (gate.state.finished) return !gate.state.disconnected
        if (gates[gate.listener] !== gate) return false // start has been queued on the server thread
        gate.pendingKick?.let {
            if (monotonicMillis() >= it.deadlineMillis) completeKick(gate, it.reason)
            return false
        }
        val rt = PxIgnis.runtimeOrNull
        if (rt == null || rt.stateGeneration != gate.generation) {
            disconnectGate(gate, RELOAD_REASON)
            return false
        }
        if (gate.state.expired(monotonicMillis())) {
            disconnectGate(gate, TIMEOUT_REASON)
            return false
        }
        return false
    }

    @JvmStatic
    fun onPong(listener: ServerConfigurationPacketListenerImpl, server: MinecraftServer, id: Int) {
        server.execute {
            val gate = gates[listener] ?: return@execute
            val kick = gate.pendingKick ?: return@execute
            if (kick.pingId == id) completeKick(gate, kick.reason)
        }
    }

    /** Routes a configuration-phase dialog click to `core:dialog`, which validates it and runs the button. */
    @JvmStatic
    fun onClick(listener: ServerConfigurationPacketListenerImpl, id: Identifier, payload: Tag?) {
        val gate = gates[listener] ?: return
        if (gate.state.finished || gate.state.disconnected) return
        val rt = PxIgnis.runtimeOrNull ?: return
        if (rt.stateGeneration != gate.generation) {
            disconnectGate(gate, RELOAD_REASON)
            return
        }
        if (gate.state.expired(monotonicMillis())) {
            disconnectGate(gate, TIMEOUT_REASON)
            return
        }
        val wrapper = gate.wrapper ?: return
        val payloadLua = payload?.let(DialogApi::payloadToLua) ?: LuaValue.NIL
        val result = try {
            callDialogFunction(
                rt.luaStateOrNull, "_connectClick",
                LuaValue.varargsOf(wrapper, LuaValue.valueOf(id.toString()), payloadLua),
            )
        } catch (e: Exception) {
            ScriptErrors.error("core:dialog", e)
            disconnectGate(gate, ERROR_REASON)
            return
        }
        if (result == null) {
            ScriptErrors.error("core:dialog", LuaError("core:dialog is not loaded, but a connection dialog is active"))
            disconnectGate(gate, ERROR_REASON)
            return
        }
        if (gate.state.disconnected) return
        when (result.arg1().optjstring("")) {
            "keep" -> Unit
            "resume" -> {
                gate.listener.send(ClientboundClearDialogPacket.INSTANCE)
                finishGate(gate)
            }
            "followup" -> {
                val json = result.arg(2)
                if (!json.istable()) {
                    ScriptErrors.error("core:dialog", LuaError("core:dialog follow-up is not a table"))
                    disconnectGate(gate, ERROR_REASON)
                    return
                }
                sendDialog(gate, json.checktable())
            }
            "disconnect" -> disconnectGate(gate, result.arg(2).optjstring("Disconnected."))
            "error" -> {
                ScriptErrors.error("core:dialog", result.arg(2).optjstring("dialog button failed"))
                disconnectGate(gate, ERROR_REASON)
            }
            else -> {
                ScriptErrors.error("core:dialog", LuaError("core:dialog returned an unknown outcome '${result.arg1().tojstring()}'"))
                disconnectGate(gate, ERROR_REASON)
            }
        }
    }

    private fun finishGate(gate: ConnectGate) {
        if (gate.state.finished) return
        gate.state.finished = true
        gates.remove(gate.listener)
        gate.wrapper?.rawset(DISCONNECTED_FLAG, LuaValue.TRUE)
        gate.storage?.releasePlayerData(gate.uuid.toString(), gate.server.playerList.getPlayer(gate.uuid) != null)
        gate.storage = null
    }

    private fun monotonicMillis(): Long = System.nanoTime() / 1_000_000

    private fun disconnectGate(gate: ConnectGate, reason: String) {
        if (gate.state.finished || gate.state.disconnected) return
        gate.state.disconnected = true
        gate.wrapper?.rawset(DISCONNECTED_FLAG, LuaValue.TRUE)
        if (gate.state.active) {
            val pingId = ThreadLocalRandom.current().nextInt()
            gate.pendingKick = PendingKick(reason, pingId, monotonicMillis() + CLEAR_TIMEOUT_MS)
            // The client's connect screen handles disconnection. Restore it before closing the channel.
            // The client handles the clear and replies to the ping on the same thread, in packet order.
            gate.listener.send(ClientboundClearDialogPacket.INSTANCE)
            gate.listener.send(ClientboundPingPacket(pingId))
            return
        }
        completeKick(gate, reason)
    }

    private fun completeKick(gate: ConnectGate, reason: String) {
        finishGate(gate)
        gate.listener.disconnect(Component.literal(reason))
    }

    private fun sendDialog(gate: ConnectGate, json: LuaTable): Boolean {
        val rt = PxIgnis.runtimeOrNull ?: run {
            finishGate(gate)
            return false
        }
        return try {
            val dialog = DialogApi.decodeDialog(rt.registries, json)
            gate.listener.send(ClientboundShowDialogPacket(Holder.direct(dialog)))
            true
        } catch (e: Exception) {
            ScriptErrors.error("core:dialog", e)
            disconnectGate(gate, ERROR_REASON)
            false
        }
    }

    /** The `_connect*` entry of the loaded `core:dialog`, or null when no script loaded it in this state. */
    private fun dialogFunction(state: LuaState?, name: String): LuaFunction? {
        if (state == null) return null
        val globals = state.globals
        val pkg = globals.get("package")
        if (!pkg.istable()) return null
        val loaded = pkg.checktable().get("loaded")
        if (!loaded.istable()) return null
        val module = loaded.checktable().get("core:dialog")
        if (!module.istable()) return null
        return module.checktable().get(name) as? LuaFunction
    }

    private fun callDialogFunction(state: LuaState?, name: String, args: Varargs): Varargs? {
        val fn = dialogFunction(state, name) ?: return null
        val thread = LuaThread(state, fn)
        val r = thread.resumeOrThrow(args)
        if (thread.status != "dead") throw LuaError("core:dialog.$name did not finish")
        return r.subargs(2)
    }
}
