package ru.pyxiion.ignis.api.util

import ru.pyxiion.ignis.PxIgnis
import ru.pyxiion.ignis.api.RefLib
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaFunction
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.ignis.luaFunctionNil

/**
 * Reactive text slots of one wrapper (a sidebar or a hologram) plus its `:watch` listeners. A slot follows a
 * `core:ref` Ref, or a function (wrapped in `ref.computed`); [clear] ends every binding and drops the listeners.
 */
internal class Reactive(
    private val owner: String,
    /** The `core:ref` of the running Lua state, whose registry ends the bindings on reload. */
    private val refs: () -> RefLib = ::runtimeRefs,
) {
    private val disposers = HashMap<String, () -> Unit>()
    private val watchers = ArrayList<LuaFunction>()

    val hasWatchers: Boolean get() = watchers.isNotEmpty()

    /**
     * Binds slot [slot] to [value] (a plain value, Ref or function); [set] receives the unwrapped value now and on
     * each change. A plain value unbinds the slot and is passed once; nil only unbinds. A [set] that throws on a
     * change is reported through the Ref's watcher failure path and the previous value stays.
     */
    fun bind(slot: String, value: LuaValue, set: (LuaValue) -> Unit) {
        unbind(slot)
        if (value.isnil()) return
        val source = sourceOf(value)
        if (source == null) {
            set(value)
            return
        }
        try {
            set(source.peek())
        } catch (e: Throwable) {
            releaseSource(value, source)
            throw e
        }
        val off = source.watch { new, _ -> set(new) }
        track(slot) { off(); releaseSource(value, source) }
    }

    /** [bind] for a text slot: [set] receives the value as a string. */
    fun text(slot: String, value: LuaValue, set: (String) -> Unit) = bind(slot, value) { set(textOf(it)) }

    /** [bind] for a property setter: nil unbinds [slot] and runs [clear]. */
    fun assign(slot: String, value: LuaValue, clear: () -> Unit = {}, set: (LuaValue) -> Unit) {
        if (value.isnil()) {
            unbind(slot)
            clear()
        } else {
            bind(slot, value, set)
        }
    }

    /** A text slot as a property: nil unbinds [slot]; a string, Ref or function binds it; anything else is ignored. */
    fun textSlot(slot: String, value: LuaValue, set: (String) -> Unit) {
        when {
            value.isnil() -> unbind(slot)
            isTextSource(value) -> text(slot, value, set)
        }
    }

    /** Binds a whole-lines Ref or function: [reset] replaces every line, [set] one (a length change resets). */
    fun lines(slot: String, value: LuaValue, set: (Int, String) -> Unit, reset: (List<String>) -> Unit) {
        unbind(slot)
        val source = sourceOf(value) ?: return
        var last = texts(source.peek())
        reset(last)
        val off = source.watch { new, _ ->
            val now = texts(new)
            val changed = diff(last, now)
            last = now
            if (changed == null) reset(now) else changed.forEach { set(it + 1, now[it]) }
        }
        track(slot) { off(); releaseSource(value, source) }
    }

    /**
     * Binds a `lines` value. A table binds each element (string, number, Ref or function) to its own slot, keyed
     * by its table index; a slot whose element is anything else stays empty. A Ref or function yielding a table is
     * diffed per slot. [commit] replaces every line (initially, and when the Ref's length changes), [setLine] one.
     */
    fun lineTable(v: LuaValue, setLine: (Int, String) -> Unit, commit: (List<String>) -> Unit) {
        unbindPrefix("line")
        if (v.isfunction() || v is RefLib.Ref) {
            lines("lines", v, setLine, commit)
        } else if (v.istable()) {
            val texts = ArrayList<String>()
            var live = false
            elements(v).forEachIndexed { index, el ->
                val slot = index + 1
                texts.add("")
                if (el.isstring() || el.isfunction() || el is RefLib.Ref) {
                    text("line:$slot", el) { s -> if (live) setLine(slot, s) else texts[slot - 1] = s }
                }
            }
            live = true
            commit(texts)
        }
    }

    // Also registered with the Lua state's RefLib, so a reload ends the binding even if its owner is still alive.
    private fun track(slot: String, off: () -> Unit) {
        val unregister = refs().register(off)
        disposers[slot] = { unregister(); off() }
    }

    /** A Ref as it is, a function wrapped in `ref.computed`, anything else null. */
    private fun sourceOf(value: LuaValue): RefLib.Ref? =
        if (value.isfunction()) refs().computed { value.call() } else value as? RefLib.Ref

    /** Stops the computed ref a function value made; a Ref belongs to the caller and stays. */
    private fun releaseSource(value: LuaValue, source: RefLib.Ref) {
        if (value.isfunction()) source.dispose()
    }

    fun unbind(slot: String) {
        disposers.remove(slot)?.let(::dispose)
    }

    fun unbindPrefix(prefix: String) {
        for (key in disposers.keys.filter { it.startsWith(prefix) }) unbind(key)
    }

    /** Ends every binding and drops the watchers. */
    fun clear() {
        val all = disposers.values.toList()
        disposers.clear()
        all.forEach(::dispose)
        watchers.clear()
    }

    fun watch(fn: LuaFunction): LuaValue {
        watchers.add(fn)
        return luaFunctionNil { _: LuaValue -> watchers.remove(fn) }
    }

    fun fire(new: () -> LuaValue, old: () -> LuaValue) {
        if (watchers.isEmpty()) return
        val n = new()
        val o = old()
        for (w in watchers.toList()) {
            try {
                w.call(n, o)
            } catch (e: LuaError) {
                refs().fail("$owner:watch", e)
            }
        }
    }

    private fun dispose(off: () -> Unit) {
        try {
            off()
        } catch (e: LuaError) {
            refs().fail("$owner:dispose", e)
        }
    }

    companion object {
        private class Owner(val entity: net.minecraft.world.entity.Entity, val reactive: Reactive)

        private val owners = HashMap<java.util.UUID, Owner>()

        /** The bindings of an entity or player (`customName`, `actionBar`), kept until [release], [sweep] or [closeAll]. */
        fun of(entity: net.minecraft.world.entity.Entity): Reactive =
            owners.getOrPut(entity.uuid) { Owner(entity, Reactive("entity")) }.reactive

        fun release(uuid: java.util.UUID) {
            owners.remove(uuid)?.reactive?.clear()
        }

        /** Server tick: ends the bindings of entities that were removed from the world. Players are released on disconnect. */
        fun sweep() {
            if (owners.isEmpty()) return
            for ((uuid, o) in owners.entries.toList()) {
                if (o.entity !is net.minecraft.server.level.ServerPlayer && o.entity.isRemoved) release(uuid)
            }
        }

        fun closeAll() {
            owners.values.toList().forEach { it.reactive.clear() }
            owners.clear()
        }

        /** A component for a text slot: a table is a component table, anything else is plain text. */
        fun component(v: LuaValue, what: String): net.minecraft.network.chat.Component =
            if (v.istable()) Text.fromLua(v, what) else net.minecraft.network.chat.Component.literal(textOf(v))

        private fun runtimeRefs(): RefLib = PxIgnis.runtimeOrNull?.refs ?: throw LuaError("PxIgnis is not initialized")

        /** Makes the running `ref.effect` depend on [self] (a container with `:watch`). */
        fun track(self: LuaValue) {
            PxIgnis.runtimeOrNull?.refs?.track(self)
        }

        fun isRef(v: LuaValue): Boolean = v is RefLib.Ref

        /** What a text slot takes: a string, a Ref or a function. */
        fun isTextSource(v: LuaValue): Boolean = v.isstring() || v.isfunction() || isRef(v)

        /** The argument check of `setLine(line, v)`. */
        fun checkLine(line: Int, v: LuaValue) {
            if (line < 1) throw LuaError("Номер строки должен быть >= 1")
            if (!isTextSource(v)) throw LuaError("setLine: a string, Ref or function is expected")
        }

        fun textOf(v: LuaValue): String = if (v.isnil()) "" else v.tojstring()

        /** The elements of a Lua array, from index 1 up to the first nil; anything but a table has none. */
        fun elements(v: LuaValue): List<LuaValue> {
            if (!v.istable()) return emptyList()
            val out = ArrayList<LuaValue>()
            var i = 1
            while (true) {
                val el = v.get(i)
                if (el.isnil()) return out
                out.add(el)
                i++
            }
        }

        /** The elements of a Lua array as strings; anything but a table is empty. */
        fun texts(v: LuaValue): List<String> = elements(v).map { textOf(it) }

        /** Indexes (0-based) whose text differs, or null when the length differs and every line must be resent. */
        fun diff(old: List<String>, new: List<String>): List<Int>? {
            if (old.size != new.size) return null
            return new.indices.filter { old[it] != new[it] }
        }
    }
}
