package ru.pyxiion.ignis.api

import ru.pyxiion.ignis.luaFunction
import ru.pyxiion.ignis.luaFunctionNil
import ru.pyxiion.ignis.luaVarFunction
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.Varargs

/** The Lua message of a failure: the error's own message, else its description. */
internal fun luaMessage(e: Throwable): String = e.message ?: e.toString()

/** The reporter of a [RefLib] without one: failures go to the script error channel at error level. */
internal fun reportScriptFailure(what: String, text: String) = ScriptErrors.error("ref", "$what: $text")

/**
 * `core:ref`: local reactive values. A [Ref] holds one value and notifies watchers after real changes; effects and
 * computed refs track every ref read through `get()` while they run and re-run when one of them changes.
 *
 * Anything with `:watch(fn)` (returning a disconnect function) that calls [track] from its read method is a valid
 * dependency, so other reactive containers (sidebars, holograms) plug in. One [RefLib] belongs to one Lua state.
 * [report] receives failures of watchers and effects (`what`, `text`); they never reach the code that changed a ref.
 */
class RefLib(private val report: (what: String, text: String) -> Unit = ::reportScriptFailure) {
    /** A ref as scripts see it: a table with the `ref` metatable. */
    inner class Ref internal constructor(@JvmField internal var value: LuaValue) : LuaTable() {
        internal var readonly = false
        internal var stop: (() -> Unit)? = null
        internal val watchers = ArrayList<Watcher>()
        private var snapshot: Array<Watcher>? = null

        internal fun watcherSnapshot(): Array<Watcher> =
            snapshot ?: watchers.toTypedArray().also { snapshot = it }

        init {
            setmetatable(meta)
        }

        /** Calls [fn] with (new, old) after every change. Returns a disconnect function, safe to call repeatedly. */
        fun watch(fn: (new: LuaValue, old: LuaValue) -> Unit): () -> Unit {
            val w = Watcher(fn)
            watchers.add(w)
            snapshot = null
            return {
                if (w.live) {
                    w.live = false
                    watchers.remove(w)
                    snapshot = null
                }
            }
        }

        /** The current value without tracking. */
        fun peek(): LuaValue = value

        /** The current value; the running effect depends on this ref. */
        fun get(): LuaValue {
            track(this)
            return value
        }

        /** Stops a computed ref from recomputing (no-op on a plain ref). */
        fun dispose() {
            stop?.invoke()
        }
    }

    internal class Watcher(val fn: (LuaValue, LuaValue) -> Unit) {
        var live = true
    }

    private inner class Effect(val fn: () -> Unit) {
        var deps = LinkedHashSet<LuaValue>()
        val subs = ArrayList<() -> Unit>()
        val children = ArrayList<() -> Unit>()
        var live = true
        var running = false
        var pending = false

        fun clear() {
            subs.forEach { it() }
            subs.clear()
            children.forEach { it() }
            children.clear()
        }

        fun schedule() {
            if (!live) return
            if (running) {
                pending = true
                return
            }
            run()
        }

        fun run() {
            var reruns = 0
            do {
                pending = false
                clear()
                deps = LinkedHashSet()
                running = true
                val saved = active
                active = this
                try {
                    fn()
                } catch (e: LuaError) {
                    fail("effect failed", e)
                } finally {
                    active = saved
                    running = false
                }
                if (live) for (dep in deps) subs.add(subscribe(dep) { schedule() })
                reruns++
                if (pending && reruns >= MAX_RERUNS) {
                    report("effect failed", "re-run limit reached, it keeps changing its own dependencies")
                    break
                }
            } while (pending && live)
        }

        fun dispose() {
            if (!live) return
            live = false
            clear()
        }
    }

    // The effect currently running (null outside effects and while watchers run).
    private var active: Effect? = null

    private val methods = LuaTable()
    internal val meta = LuaTable()

    /** The module table: `new`, `effect`, `computed`, `isRef`, `track`. */
    val module = LuaTable()

    init {
        meta.rawset("__index", methods)
        meta.rawset("__name", LuaValue.valueOf("ref"))
        installMethods()
        module.rawset("new", luaVarFunction { args -> newRef(args.arg(1)) })
        module.rawset("effect", luaVarFunction { args ->
            val fn = functionArg("ref.effect", args.arg(1))
            val dispose = effect { fn.call() }
            luaVarFunction { dispose(); LuaValue.NIL }
        })
        module.rawset("computed", luaVarFunction { args ->
            val fn = functionArg("ref.computed", args.arg(1))
            computed { fn.call() }
        })
        module.rawset("isRef", luaVarFunction { args -> LuaValue.valueOf(isRef(args.arg(1))) })
        module.rawset("track", luaVarFunction { args ->
            track(args.arg(1))
            LuaValue.NIL
        })
    }

    fun newRef(initial: LuaValue): Ref = Ref(initial)

    fun isRef(v: LuaValue): Boolean = v is Ref

    /** Registers [dep] as a dependency of the running effect. Reactive containers call this from their read methods. */
    fun track(dep: LuaValue) {
        active?.deps?.add(dep)
    }

    /**
     * Runs [fn] now and again whenever a ref it read changes. The dependencies are collected afresh on each run.
     * Effects created inside [fn] belong to that run and are disposed before the next one. Returns `dispose`.
     */
    fun effect(fn: () -> Unit): () -> Unit {
        val parent = active
        val e = Effect(fn)
        lateinit var unregister: () -> Unit
        val dispose = {
            e.dispose()
            unregister()
        }
        unregister = register { e.dispose() }
        parent?.children?.add(dispose)
        e.run()
        return dispose
    }

    // Everything that outlives a call and must end with the Lua state: effects, computed refs, sidebar/hologram bindings.
    private val live = LinkedHashSet<() -> Unit>()

    /** Registers [dispose] to run on [disposeAll]. Returns a function that forgets it. */
    fun register(dispose: () -> Unit): () -> Unit {
        live.add(dispose)
        return { live.remove(dispose) }
    }

    /** Ends every registered effect, computed ref and binding. Called when the Lua state is dropped. */
    fun disposeAll() {
        for (d in live.toList()) {
            try {
                d()
            } catch (e: LuaError) {
                fail("dispose failed", e)
            }
        }
        live.clear()
    }

    /** A read-only ref holding `fn()`, recomputed when the refs it reads change. `dispose()` stops recomputing. */
    fun computed(fn: () -> LuaValue): Ref {
        val r = Ref(LuaValue.NIL)
        r.stop = effect { assign(r, fn()) }
        r.readonly = true
        return r
    }

    // Replaces the value and notifies; the one write path (computed refs use it too).
    private fun assign(r: Ref, v: LuaValue) {
        val old = r.value
        if (v.raweq(old)) return
        r.value = v
        notify(r, v, old)
    }

    private fun notify(r: Ref, new: LuaValue, old: LuaValue) {
        if (r.watchers.isEmpty()) return
        val saved = active
        active = null
        try {
            // Additions wait for the next notification (including a nested one).
            // A disconnected watcher still in this snapshot is skipped via its live flag.
            if (r.watchers.size == 1) notifyWatcher(r.watchers[0], new, old)
            else for (w in r.watcherSnapshot()) notifyWatcher(w, new, old)
        } finally {
            active = saved
        }
    }

    private fun notifyWatcher(w: Watcher, new: LuaValue, old: LuaValue) {
        if (!w.live) return
        try {
            w.fn(new, old)
        } catch (e: LuaError) {
            fail("watcher failed", e)
        }
    }

    /** Subscribes [onChange] to a ref directly, to any other container through its `:watch`. Returns the disconnect. */
    private fun subscribe(dep: LuaValue, onChange: () -> Unit): () -> Unit {
        if (dep is Ref) return dep.watch { _, _ -> onChange() }
        val off = dep.get("watch").call(dep, luaFunctionNil { _: LuaValue -> onChange() })
        return {
            try {
                if (off.isfunction()) off.call()
            } catch (e: LuaError) {
                fail("disconnect failed", e)
            }
        }
    }

    /** Reports a failure of script code this state runs (a watcher, an effect, a binding); [what] says where. */
    internal fun fail(what: String, e: LuaError) = report(what, luaMessage(e))

    private fun functionArg(name: String, v: LuaValue): LuaValue {
        if (!v.isfunction()) throw LuaError("$name: a function is expected")
        return v
    }

    private fun self(args: Varargs): Ref =
        args.arg(1) as? Ref ?: throw LuaError("ref: a ref is expected as self (use r:method())")

    private fun writable(r: Ref): Ref {
        if (r.readonly) throw LuaError("ref: a computed ref is read-only")
        return r
    }

    private fun installMethods() {
        fun method(name: String, f: (Varargs) -> LuaValue) = methods.rawset(name, luaVarFunction { args -> f(args) })

        methods.rawset("get", luaFunction { r: LuaValue -> self(r).get() })
        methods.rawset("peek", luaFunction { r: LuaValue -> self(r).peek() })
        methods.rawset("set", luaFunctionNil { r: LuaValue, value: LuaValue ->
            assign(writable(self(r)), value)
        })
        method("update") { args ->
            val r = writable(self(args))
            val fn = functionArg("ref.update", args.arg(2))
            assign(r, fn.call(r.value))
            LuaValue.NIL
        }
        method("watch") { args ->
            val r = self(args)
            val fn = functionArg("ref.watch", args.arg(2))
            val off = r.watch { new, old -> fn.call(new, old) }
            val forget = register(off)
            luaVarFunction { off(); forget(); LuaValue.NIL }
        }
        method("dispose") { args ->
            self(args).dispose()
            LuaValue.NIL
        }

        shortcut("inc", "number", "number", LuaValue.valueOf(1)) { v, n -> v.add(n) }
        shortcut("dec", "number", "number", LuaValue.valueOf(1)) { v, n -> v.sub(n) }
        shortcut("mul", "number", "number", null) { v, n -> v.mul(n) }
        shortcut("div", "number", "number", null) { v, n -> v.div(n) }
        shortcut("append", "string", "string", null) { v, s -> LuaValue.valueOf(v.tojstring() + s.tojstring()) }
        shortcut("toggle", "boolean", null, null) { v, _ -> LuaValue.valueOf(!v.toboolean()) }
    }

    // Shortcut over `update`: checks the current value and the argument, then writes through `assign`. `argKind` is
    // null for none; `default` makes the argument optional.
    private fun shortcut(
        name: String, kind: String, argKind: String?, default: LuaValue?, apply: (LuaValue, LuaValue) -> LuaValue,
    ) {
        methods.rawset(name, luaVarFunction { args ->
            val r = writable(self(args))
            if (r.value.typename() != kind) {
                throw LuaError("ref:$name: the value is a ${r.value.typename()}, expected a $kind")
            }
            var arg = args.arg(2)
            if (arg.isnil() && default != null) arg = default
            if (argKind != null) {
                val t = arg.typename()
                if (t != argKind && !(argKind == "string" && t == "number")) {
                    throw LuaError("ref:$name: a $argKind is expected")
                }
            }
            assign(r, apply(r.value, arg))
            LuaValue.NIL
        })
    }

    companion object {
        const val MAX_RERUNS = 100
    }
}
