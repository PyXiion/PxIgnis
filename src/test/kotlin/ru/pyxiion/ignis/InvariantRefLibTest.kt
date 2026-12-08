package ru.pyxiion.ignis

import ru.pyxiion.ignis.api.RefLib
import ru.pyxiion.ignis.api.util.Reactive
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Invariants of `core:ref` ([RefLib]) and the text helpers of [Reactive], driven straight from Kotlin: no Lua state and
 * no Minecraft classes. Every test names the production line it pins; break that line and an assertion fails.
 */
class InvariantRefLibTest {
    private val failures = ArrayList<String>()
    private val lib = RefLib { what, text -> failures += "$what: $text" }

    private fun ref(v: LuaValue): RefLib.Ref = lib.newRef(v)

    private fun num(i: Int): LuaValue = LuaValue.valueOf(i)

    private fun set(r: RefLib.Ref, v: LuaValue) {
        r.get("set").call(r, v)
    }

    private fun get(r: RefLib.Ref): LuaValue = r.get("get").call(r)

    // RefLib.kt:212-215 — the single write path: `if (v.raweq(old)) return` (line 213) is the only thing that decides
    // whether a set notifies, so "same value" is exactly "raweq" and every other value notifies once.
    @Test
    fun `assign skips notification when the new value is raweq the old one`() {
        val r = ref(num(0))
        var calls = 0
        val seen = ArrayList<String>()
        r.watch { new, old ->
            calls++
            seen += "${old.tojstring()}>${new.tojstring()}"
        }
        set(r, num(1))
        set(r, num(1))
        assertEquals(1, calls, "the same value twice notifies once")
        assertEquals(listOf("0>1"), seen, "the old value handed to the watcher is the previous one")

        // pxluanova has no separate double for an integral value: LuaDouble.valueOf (lines 71-73) returns a LuaInteger
        // when `d == id`, and LuaInteger.raweq(double) (line 145) compares by value. So 1 and 1.0 are the same value
        // and setting 1 then 1.0 does NOT notify — there is no int/double asymmetry in this VM.
        assertEquals(LuaValue.valueOf(1), LuaValue.valueOf(1.0))
        assertEquals(true, LuaValue.valueOf(1).raweq(LuaValue.valueOf(1.0)))
        set(r, LuaValue.valueOf(1.0))
        assertEquals(1, calls, "1 then 1.0 is the same LuaInteger here")

        // A fractional double is a real LuaDouble and raweq compares the numbers (LuaDouble.java:122).
        set(r, LuaValue.valueOf(2.5))
        set(r, LuaValue.valueOf(2.5))
        assertEquals(2, calls, "2.5 twice notifies once")

        // String equality is by content (LuaString.raweq(LuaString), line 475); tables are compared by identity
        // (LuaValue.raweq(LuaValue), line 2091: `this == val`), since raweq does not look at metatables.
        set(r, LuaValue.valueOf("x"))
        set(r, LuaValue.valueOf("x"))
        assertEquals(3, calls, "an equal string is not a change")
        val t = LuaValue.tableOf()
        set(r, t)
        set(r, t)
        assertEquals(4, calls, "the same table twice notifies once")
        set(r, LuaValue.tableOf())
        assertEquals(5, calls, "an equal-looking but distinct table is a change")
        assertEquals(emptyList<String>(), failures)
    }

    // RefLib.kt:37-45 — the disconnect guards on `w.live` (line 41), so a repeated call neither throws nor touches
    // another watcher; the watcher list is the only state that decides what runs (line 222-223).
    @Test
    fun `a watcher disconnect is idempotent`() {
        val r = ref(num(0))
        val seen = ArrayList<String>()
        val offFirst = r.watch { new, _ -> seen += "first$new" }
        val offSecond = r.watch { new, _ -> seen += "second$new" }
        assertEquals(2, r.watchers.size)

        offFirst()
        assertEquals(1, r.watchers.size, "the watcher is gone after the first call")
        offFirst() // must not throw
        offFirst()
        assertEquals(1, r.watchers.size, "a repeated disconnect must not drop the other watcher")

        set(r, num(1))
        assertEquals(listOf("second1"), seen)

        offSecond()
        offSecond()
        assertEquals(0, r.watchers.size)
        set(r, num(2))
        assertEquals(listOf("second1"), seen, "nothing fires after both disconnects")
        assertEquals(emptyList<String>(), failures)
    }

    // RefLib.kt:91-114 — every run starts from an empty dependency set (line 96) and resubscribes once per dep
    // (line 108), while clear() (line 95) drops the previous subscriptions, so a branch not taken stops being a dep.
    @Test
    fun `an effect depends on the refs its last run read and runs once per change`() {
        val useA = ref(LuaValue.TRUE)
        val a = ref(LuaValue.valueOf("a1"))
        val b = ref(LuaValue.valueOf("b1"))
        val runs = ArrayList<String>()
        lib.effect {
            runs += if (useA.get().toboolean()) a.get().tojstring() else b.get().tojstring()
        }
        assertEquals(listOf("a1"), runs)

        set(b, LuaValue.valueOf("b2"))
        assertEquals(1, runs.size, "b is not a dependency while that branch is not taken")
        set(a, LuaValue.valueOf("a2"))
        assertEquals(listOf("a1", "a2"), runs, "one run per change")
        assertEquals(1, a.watchers.size, "the ref is subscribed once, not once per run")
        assertEquals(1, useA.watchers.size)

        set(useA, LuaValue.FALSE)
        assertEquals(listOf("a1", "a2", "b2"), runs, "the branch switch re-reads b")
        set(a, LuaValue.valueOf("a3"))
        assertEquals(3, runs.size, "a left the dependency set")
        assertEquals(0, a.watchers.size, "its subscription went with it")
        set(b, LuaValue.valueOf("b3"))
        assertEquals(listOf("a1", "a2", "b2", "b3"), runs, "b is the dependency now, once")
        assertEquals(emptyList<String>(), failures)
    }

    // RefLib.kt:82-88, 94-95 — a run unsubscribes everything before calling `fn` (line 95), so a write to a ref the
    // effect read cannot schedule it: `pending` never becomes true and `running` is false again after the body.
    // Note: the MAX_RERUNS guard (lines 110-113, 323) cannot be reached through a plain Ref — the self-write has no
    // surviving subscription. A self-writing effect does not re-run 100 times; it does not re-run at all. The guard is
    // pinned separately, through a dependency that cannot be disconnected.
    @Test
    fun `a write to a ref the effect itself reads does not recurse`() {
        val trigger = ref(num(0))
        val loop = ref(num(0))
        var runs = 0
        lib.effect {
            trigger.get()
            runs++
            set(loop, num(loop.get().toint() + 1))
        }
        assertEquals(1, runs)
        assertEquals(1, loop.peek().toint(), "the first write landed")

        set(trigger, num(1))
        assertEquals(2, runs, "the self-write does not feed a re-run")
        assertEquals(2, loop.peek().toint())
        assertEquals(emptyList<String>(), failures, "no re-run limit report")

        set(trigger, num(2))
        assertEquals(3, runs, "a later change still runs it once, so nothing is left running or pending")
        assertEquals(3, loop.peek().toint())
    }

    // RefLib.kt:82-89, 110-113, 323 — `pending` (set at line 85 while running) plus MAX_RERUNS stops an effect that
    // keeps scheduling itself: one report and a break, and `running` is already false again (line 106 runs before the
    // check). Reaching it needs a dependency that cannot be disconnected — run() drops its subscriptions at line 95
    // before the body, so only a `:watch` that hands out no disconnect keeps the listener alive across runs.
    @Test
    fun `the rerun limit stops an effect that keeps scheduling itself`() {
        val listeners = ArrayList<LuaValue>()
        val box = LuaValue.tableOf()
        box.set(
            "watch",
            luaFunction { _: LuaValue, fn: LuaValue ->
                listeners += fn // no disconnect returned: subscribe()'s `off` is nil and stays inert
                LuaValue.NIL
            },
        )
        val fire = ref(num(0))
        var runs = 0
        lib.effect {
            lib.track(box)
            fire.get()
            runs++
            listeners.forEach { it.call() } // schedules this very effect while it runs
        }
        assertEquals(1, runs, "the first run had no listener yet")
        assertEquals(emptyList<String>(), failures)

        set(fire, num(1))
        assertEquals(RefLib.MAX_RERUNS + 1, runs, "the guard stops the cascade after MAX_RERUNS passes")
        assertEquals(1, failures.size, "exactly one report for the limit")
        assertTrue(
            failures[0].startsWith("effect failed: ") && failures[0].contains("re-run limit"),
            failures[0],
        )

        set(fire, num(2))
        assertEquals(1 + 2 * RefLib.MAX_RERUNS, runs, "not left running: an external change runs it again")
        assertEquals(2, failures.size)
    }

    // RefLib.kt:218-232 — notify() nulls `active` for the watchers (line 220) and restores it afterwards (line 231),
    // so a ref read inside a watcher is not added to the dependency set of the effect that caused the change.
    @Test
    fun `a read inside a watcher does not become a dependency of the effect`() {
        val other = ref(num(10))
        val watched = ref(num(0))
        var watcherRuns = 0
        watched.watch { _, _ ->
            watcherRuns++
            other.get()
        }
        val effectRef = ref(num(0))
        val runs = ArrayList<Int>()
        lib.effect {
            runs += get(effectRef).toint()
            if (runs.size == 1) set(watched, num(1)) // fires the watcher while this effect is active
        }
        assertEquals(listOf(0), runs)
        assertEquals(1, watcherRuns)

        set(other, num(11))
        assertEquals(1, runs.size, "other was read by the watcher, not by the effect")

        set(effectRef, num(1))
        assertEquals(listOf(0, 1), runs, "the effect's own ref still tracks")
        assertEquals(emptyList<String>(), failures)
    }

    // RefLib.kt:117-121, 167-179 — an effect created inside a run is owned by that run (line 176) and its dispose is
    // called before the parent re-runs (line 79); dispose() returns early when not live (line 118), so a second call
    // is safe, and a disposed effect has no subscriptions left (line 120).
    @Test
    fun `an effect created inside a run is disposed before the parent reruns`() {
        val parent = ref(num(0))
        val child = ref(num(0))
        val childRuns = ArrayList<Int>()
        var parentRuns = 0
        val disposeParent = lib.effect {
            parentRuns++
            parent.get()
            lib.effect { childRuns += child.get().toint() }
        }
        assertEquals(1, parentRuns)
        assertEquals(listOf(0), childRuns)

        set(child, num(1))
        assertEquals(listOf(0, 1), childRuns)
        set(parent, num(1))
        assertEquals(2, parentRuns)
        assertEquals(listOf(0, 1, 1), childRuns, "the old child was disposed, the new one ran once")
        set(child, num(2))
        assertEquals(listOf(0, 1, 1, 2), childRuns, "only the new child is subscribed")

        disposeParent()
        disposeParent() // twice is safe
        set(parent, num(2))
        set(child, num(3))
        assertEquals(2, parentRuns, "a disposed effect never runs again")
        assertEquals(4, childRuns.size)
        assertEquals(emptyList<String>(), failures)
    }

    // RefLib.kt:203-208, 58-60, 256-260 — a computed ref starts as NIL but its constructor effect runs `fn` at once
    // (line 205), so the first value is fn()'s; `readonly` (line 206) makes writable() throw (line 258) and dispose()
    // ends the recompute effect through `stop`.
    @Test
    fun `a computed ref is read-only and stops recomputing when disposed`() {
        val src = ref(num(2))
        var evals = 0
        val c = lib.computed {
            evals++
            num(src.get().toint() * 3)
        }
        assertEquals(1, evals, "the constructor effect runs fn immediately")
        assertEquals(6, c.peek().toint(), "the initial value is fn()'s result, not nil")
        assertEquals(6, get(c).toint())
        set(src, num(3))
        assertEquals(2, evals)
        assertEquals(9, c.peek().toint())

        val setError = assertFailsWith<LuaError> { set(c, num(1)) }
        assertTrue(setError.message!!.contains("read-only"), setError.message!!)
        assertFailsWith<LuaError> { c.get("update").call(c, luaFunction { _: LuaValue -> num(1) }) }
        assertEquals(9, c.peek().toint(), "a rejected write leaves the value alone")

        c.dispose()
        c.dispose() // twice is safe
        set(src, num(4))
        assertEquals(2, evals, "a disposed computed does not recompute")
        assertEquals(9, c.peek().toint())
        assertFailsWith<LuaError> { set(c, num(1)) }

        val plain = ref(num(1))
        plain.dispose() // a plain ref has no stop: the call is a no-op
        set(plain, num(2))
        assertEquals(2, plain.peek().toint())
        assertEquals(emptyList<String>(), failures)
    }

    // RefLib.kt:184-200 — disposeAll walks a snapshot of the registry (lines 192-198); a dispose that throws LuaError
    // is reported and swallowed (line 195) so the rest still run, every entry runs exactly once, and the unregister
    // returned by register() removes its entry up front (line 187).
    @Test
    fun `disposeAll runs every dispose once and survives a throwing one`() {
        val order = ArrayList<String>()
        var counted = 0
        lib.register {
            order += "first"
            counted++
        }
        lib.register {
            order += "second"
            throw LuaError("boom")
        }
        lib.register {
            order += "third"
            counted++
        }
        val forgotten = ArrayList<String>()
        val unregister = lib.register { forgotten += "forgotten" }
        unregister()
        unregister() // Set.remove of an absent entry

        lib.disposeAll()
        assertEquals(3, order.size, "a failing dispose does not skip the rest")
        assertEquals(setOf("first", "second", "third"), order.toSet(), "every registration ran exactly once")
        assertEquals(2, counted, "each non-failing dispose ran once")
        assertEquals(emptyList<String>(), forgotten, "an unregistered dispose does not run")
        assertEquals(listOf("dispose failed: boom"), failures)

        lib.disposeAll()
        assertEquals(3, order.size, "the registry is cleared, a second call runs nothing")
        assertEquals(1, failures.size)
    }

    // Reactive.kt:212-225 — the pure helpers a text slot builds on: nil becomes empty text, elements stop at the first
    // nil, a diff is 0-based indexes or null when the length changed.
    @Test
    fun `text helpers convert and diff slot values`() {
        assertEquals("", Reactive.textOf(LuaValue.NIL))
        assertEquals("7", Reactive.textOf(num(7)))
        assertEquals("a", Reactive.textOf(LuaValue.valueOf("a")))
        assertEquals("true", Reactive.textOf(LuaValue.TRUE))
        assertEquals("2.5", Reactive.textOf(LuaValue.valueOf(2.5)))

        val arr = LuaValue.tableOf()
        arr.set(1, LuaValue.valueOf("a"))
        arr.set(2, num(2))
        arr.set(3, LuaValue.NIL)
        arr.set(4, LuaValue.valueOf("d"))
        assertEquals(listOf("a", "2"), Reactive.texts(arr), "elements stop at the first nil")
        assertEquals(2, Reactive.elements(arr).size)
        assertEquals(emptyList<LuaValue>(), Reactive.elements(LuaValue.valueOf("x")))
        assertEquals(emptyList<String>(), Reactive.texts(LuaValue.tableOf()))

        assertEquals(emptyList<Int>(), Reactive.diff(listOf("a", "b"), listOf("a", "b")))
        assertEquals(listOf(1), Reactive.diff(listOf("a", "b", "c"), listOf("a", "x", "c")), "0-based indexes")
        assertEquals(listOf(0, 2), Reactive.diff(listOf("a", "b", "c"), listOf("x", "b", "y")))
        assertNull(Reactive.diff(listOf("a"), emptyList()), "a length change resends every line")
        assertNull(Reactive.diff(emptyList(), listOf("a")))
    }

    // Reactive.kt:204-210 — isTextSource is what setLine accepts; numbers pass because a LuaNumber is a LuaString in
    // this VM (AGENTS.md), and checkLine rejects a line below 1 and anything that is not a text source.
    @Test
    fun `text sources and the setLine argument check`() {
        val r = lib.newRef(num(0))
        assertTrue(Reactive.isTextSource(LuaValue.valueOf("s")))
        assertTrue(Reactive.isTextSource(luaFunctionZero { LuaValue.NIL }))
        assertTrue(Reactive.isTextSource(r))
        assertTrue(Reactive.isTextSource(num(3)), "a number is a string in pxluanova")
        assertFalse(Reactive.isTextSource(LuaValue.tableOf()))
        assertFalse(Reactive.isTextSource(LuaValue.NIL))
        assertFalse(Reactive.isTextSource(LuaValue.TRUE))

        Reactive.checkLine(1, LuaValue.valueOf("a"))
        Reactive.checkLine(2, r)
        Reactive.checkLine(3, luaFunctionZero { LuaValue.NIL })
        val line = assertFailsWith<LuaError> { Reactive.checkLine(0, LuaValue.valueOf("a")) }
        assertTrue(line.message!!.contains(">= 1"), line.message!!)
        assertFailsWith<LuaError> { Reactive.checkLine(-3, LuaValue.valueOf("a")) }
        val kind = assertFailsWith<LuaError> { Reactive.checkLine(1, LuaValue.tableOf()) }
        assertTrue(kind.message!!.contains("string, Ref or function"), kind.message!!)
        assertEquals(emptyList<String>(), failures)
    }
}
