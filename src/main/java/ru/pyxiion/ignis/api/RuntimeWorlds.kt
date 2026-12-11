package ru.pyxiion.ignis.api

import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import ru.pyxiion.ignis.Platform
import ru.pyxiion.ignis.api.wrapper.WorldWrap
import ru.pyxiion.ignis.luaTableOf
import ru.pyxiion.ignis.luaVarFunction
import ru.pyxiion.luanova.vm2.*
import java.util.IdentityHashMap
import java.util.UUID
import java.util.WeakHashMap

/** Main-thread-only runtime ownership. The backend may spill evicted chunks to scratch storage. */
internal object RuntimeWorlds {
    private const val LIMIT = 32
    private class Entry(val server: MinecraftServer, var delete: (() -> Unit)?) {
        val wraps = WeakHashMap<LuaTable, Boolean>()
        var retiring = false
        var closing = false
    }
    private val managed = IdentityHashMap<ServerLevel, Entry>()
    private val opening = HashSet<Identifier>()
    private val retired = WeakHashMap<ServerLevel, Boolean>()
    private val alreadyClosed = luaVarFunction { LuaValue.TRUE }
    private fun reject(reason: String) = LuaValue.varargsOf(LuaValue.NIL, LuaValue.valueOf(reason))

    fun library(server: MinecraftServer) = luaTableOf("create" to luaVarFunction { args ->
        require(args.narg() == 0) { "mc.worlds.create() takes no arguments" }
        check(server.isSameThread) { "world management requires the server thread" }
        // Deletion is queued. Count an instance until the native registry actually releases it.
        sweep(server)
        check(managed.size + opening.size < LIMIT) { "runtime world limit ($LIMIT, including closing worlds)" }
        val id = Identifier.fromNamespaceAndPath("pxignis_runtime", "room_" + UUID.randomUUID().toString().replace("-", ""))
        opening.add(id)
        val (level, delete) = try { Platform.host.createWorld(server, id) } finally { opening.remove(id) }
        managed[level] = Entry(server, delete)
        WorldWrap.wrap(level)
    })

    fun checkOpen(level: ServerLevel) {
        if (managed[level]?.closing == true || retired.containsKey(level)) throw LuaError("runtime world is closed")
        if (opening.isNotEmpty() && level.dimension().identifier() in opening) throw LuaError("runtime world is opening")
    }

    fun track(level: ServerLevel, table: LuaTable) {
        checkOpen(level)
        val entry = managed[level] ?: return
        entry.wraps[table] = true
    }

    fun close(self: LuaValue): Varargs {
        if (self.checktable().rawget("close") === alreadyClosed) return LuaValue.TRUE
        val data = self.rawget("__pxrp_object")
        val level = (if (data.isuserdata()) data.touserdata() else null) as? ServerLevel ?: return reject("not_managed")
        val entry = managed[level] ?: return reject("not_managed")
        check(entry.server.isSameThread) { "world management requires the server thread" }
        return requestClose(level, entry)
    }

    private fun requestClose(level: ServerLevel, entry: Entry): Varargs {
        if (entry.closing) return LuaValue.TRUE
        if (level.players().isNotEmpty()) return reject("occupied")
        entry.closing = true
        try {
            entry.delete!!.invoke()
        } catch (failure: Throwable) {
            entry.closing = false
            throw failure
        }
        entry.delete = null
        retired[level] = true
        invalidate(entry)
        return LuaValue.TRUE
    }

    private fun invalidate(entry: Entry) {
        entry.wraps.keys.forEach { wrapper ->
            // No closed Lua reference keeps a whole ServerLevel alive; the only remaining method is idempotent.
            wrapper.rawset("close", alreadyClosed)
            wrapper.rawset("__pxrp_object", LuaValue.NIL)
        }
        entry.wraps.clear()
    }

    fun canEnter(level: ServerLevel) = managed[level]?.let { !it.retiring && !it.closing } ?: true

    fun retireOnReload(server: MinecraftServer) {
        managed.values.filter { it.server === server }.forEach { it.retiring = true }
        sweep(server)
    }

    fun sweep(server: MinecraftServer) {
        if (managed.isEmpty()) return
        // A successful script reload retires old matches. Never kick their players.
        for ((world, entry) in managed) {
            if (entry.server === server && entry.retiring && !entry.closing && world.players().isEmpty())
                requestClose(world, entry)
        }
        managed.entries.removeIf { (world, entry) ->
            if (entry.server !== server || !entry.closing || server.getLevel(world.dimension()) === world) false
            else true
        }
    }

    fun stopped(server: MinecraftServer) {
        managed.entries.removeIf { (_, entry) ->
            if (entry.server !== server) false
            else { invalidate(entry); true }
        }
    }
}
