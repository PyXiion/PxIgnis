package ru.pyxiion.ignis

import ru.pyxiion.ignis.events.EventCatalog
import ru.pyxiion.ignis.events.EventDef
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.Varargs
import ru.pyxiion.luanova.vm2.lib.VarArgFunction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The [EventBus] invariants that [EventBusTest] and [EventModelTest] do not pin: the insert position after a
 * removal, the `handlers`/`byId` bookkeeping, per-handler throttle clocks, removal during dispatch, the order in
 * which cancellation takes effect, fail-closed errors, the free no-listener path, the event-name predicate and the
 * preconditions of `e:cancel()`.
 *
 * Each test names the production line it pins in its kdoc.
 */
class InvariantEventBusTest {
    private val noBuiltins = EventCatalog(emptyList())
    private val builtins = EventCatalog(listOf(EventDef("block.break", true), EventDef("player.join", false)))

    private fun handler(block: (Varargs) -> Varargs = { LuaValue.NIL }) = object : VarArgFunction() {
        override fun invoke(args: Varargs): Varargs = block(args)
    }

    /** Runs [block] with [ScriptErrors.sink] collecting, so the error is observed instead of only logged. */
    private fun <T> collectingErrors(block: () -> T): Pair<T, List<ScriptErrors.Message>> {
        val messages = mutableListOf<ScriptErrors.Message>()
        ScriptErrors.sink = { messages += it }
        try {
            return block() to messages
        } finally {
            ScriptErrors.sink = null
        }
    }

    // Invariant 1: EventBus.kt:118-121 (insert after every same-or-higher priority) + :139 (ordered removal).

    @Test
    fun `handlers run by descending priority, ties in registration order, and a removal keeps that order`() {
        val bus = EventBus("", noBuiltins)
        val log = mutableListOf<String>()
        bus.on("t:order", handler { log += "a10"; LuaValue.NIL }, HandlerOptions(priority = 10))
        val top = bus.on("t:order", handler { log += "b30"; LuaValue.NIL }, HandlerOptions(priority = 30))
        bus.on("t:order", handler { log += "c20"; LuaValue.NIL }, HandlerOptions(priority = 20))
        bus.on("t:order", handler { log += "d20"; LuaValue.NIL }, HandlerOptions(priority = 20))

        bus.emit("t:order", LuaValue.NONE)
        assertEquals(listOf("b30", "c20", "d20", "a10"), log)

        // Removing the first handler must not disturb the relative order of the rest; a new highest-priority
        // handler goes back to the front because the insert position is computed from the live list.
        assertTrue(bus.off(top))
        log.clear()
        bus.emit("t:order", LuaValue.NONE)
        assertEquals(listOf("c20", "d20", "a10"), log)

        log.clear()
        bus.on("t:order", handler { log += "e30"; LuaValue.NIL }, HandlerOptions(priority = 30))
        bus.on("t:order", handler { log += "f20"; LuaValue.NIL }, HandlerOptions(priority = 20))
        bus.on("t:order", handler { log += "g_neg"; LuaValue.NIL }, HandlerOptions(priority = -1))
        bus.emit("t:order", LuaValue.NONE)
        assertEquals(listOf("e30", "c20", "d20", "f20", "a10", "g_neg"), log)
    }

    // Invariant 2: EventBus.kt:135-141 (both maps updated, the name is dropped once its list empties) and the
    // readers at :145 / :148 agreeing with that state.

    @Test
    fun `off empties both maps, so hasHandlers and stats never report a removed handler`() {
        val bus = EventBus("", noBuiltins)
        val first = bus.on("t:a", handler())
        val second = bus.on("t:a", handler())
        val other = bus.on("t:b", handler())
        assertEquals(mapOf("t:a" to 2, "t:b" to 1), bus.stats())

        assertTrue(bus.off(first))
        assertEquals(mapOf("t:a" to 1, "t:b" to 1), bus.stats(), "off(first) did not drop one count")

        assertTrue(bus.off(second))
        assertEquals(mapOf("t:b" to 1), bus.stats(), "the emptied event is still reported, with a zero count")
        assertFalse(bus.hasHandlers("t:a"), "hasHandlers disagrees with the emptiness of the list")
        assertTrue(bus.hasHandlers("t:b"), "the untouched event lost its handler")

        // Forgetting the id on removal would let a second off() find it again.
        assertFalse(bus.off(first), "a removed handler was still found in byId")
        assertFalse(bus.off(second), "a removed handler was still found in byId")
        assertEquals(mapOf("t:b" to 1), bus.stats())

        assertTrue(bus.off(other))
        assertEquals(emptyMap<String, Int>(), bus.stats())
        assertFalse(bus.hasHandlers("t:b"))
    }

    // Invariant 3: EventBus.kt:188-191 (clock comparison, budget set only when the handler runs).

    @Test
    fun `a custom clock gates each handler's own throttle and a skip costs nothing`() {
        var now = 0L
        val bus = EventBus("", noBuiltins, stateProvider = { null }, clock = { now })
        val slow = mutableListOf<Long>()
        val fast = mutableListOf<Long>()
        bus.on("t:th", handler { slow += now; LuaValue.NIL }, HandlerOptions(throttle = 5))
        bus.on("t:th", handler { fast += now; LuaValue.NIL }, HandlerOptions(throttle = 1))

        for (t in listOf(0L, 0L, 4L, 5L, 9L, 10L, 10L)) {
            now = t
            bus.emit("t:th", LuaValue.NONE)
        }

        // Runs at 0, then only once now >= nextAllowedTick (5, then 10); never twice for the same tick.
        assertEquals(listOf(0L, 5L, 10L), slow)
        // The slow handler's skips are charged to it alone: the fast handler keeps its own budget (throttle 1).
        assertEquals(listOf(0L, 4L, 5L, 9L, 10L), fast)
    }

    // Invariant 4: EventBus.kt:183-185 (snapshot loop, removed flag).

    @Test
    fun `a handler that removes itself and a later handler mid-dispatch does not break iteration`() {
        val bus = EventBus("", noBuiltins)
        val log = mutableListOf<String>()
        var self = 0
        var victim = 0
        self = bus.on("t:rm", handler {
            log += "first"
            bus.off(self)
            bus.off(victim)
            LuaValue.NIL
        })
        bus.on("t:rm", handler { log += "second"; LuaValue.NIL })
        victim = bus.on("t:rm", handler { log += "third"; LuaValue.NIL })

        bus.emit("t:rm", LuaValue.NONE)
        assertEquals(listOf("first", "second"), log, "a mid-dispatch removal corrupted the iteration")

        log.clear()
        bus.emit("t:rm", LuaValue.NONE)
        assertEquals(listOf("second"), log, "a handler removed mid-dispatch kept running")

        // Removing a handler that has already run must not disturb the ones still to come.
        val later = EventBus("", noBuiltins)
        val keep = mutableListOf<String>()
        val earlier = later.on("t:keep", handler { keep += "first"; LuaValue.NIL })
        later.on("t:keep", handler { keep += "second"; later.off(earlier); LuaValue.NIL })
        later.on("t:keep", handler { keep += "third"; LuaValue.NIL })
        later.emit("t:keep", LuaValue.NONE)
        assertEquals(listOf("first", "second", "third"), keep)
    }

    // Invariant 5: EventBus.kt:186-187 (the flag is re-read before every handler) and :194 (a non-cancellable
    // event can never end up cancelled).

    @Test
    fun `cancellation by a late handler does not retroactively skip the handlers that already ran`() {
        val bus = EventBus("", builtins)
        val log = mutableListOf<String>()
        bus.on("block.break", handler { log += "early"; LuaValue.NIL }, HandlerOptions(priority = 100))
        bus.on(
            "block.break",
            handler { args ->
                log += "canceller"
                val e = args.checktable(1)
                e.get("cancel").call(e, LuaValue.valueOf("nope"))
                LuaValue.NIL
            },
            HandlerOptions(priority = 50),
        )
        bus.on("block.break", handler { log += "skipped"; LuaValue.NIL })
        bus.on(
            "block.break",
            handler { args ->
                log += "audit ${args.checktable(1).get("cancelled").toboolean()}"
                LuaValue.NIL
            },
            HandlerOptions(receiveCancelled = true),
        )

        val result = bus.post("block.break")
        assertTrue(result.cancelled)
        assertEquals("nope", result.reason, "the reason given to e:cancel was not exposed on the result")
        assertEquals(listOf("early", "canceller", "audit true"), log)
    }

    @Test
    fun `a custom event cancelled by a late handler keeps the handlers that already ran`() {
        val bus = EventBus("", noBuiltins)
        val log = mutableListOf<String>()
        bus.on("t:c", handler { log += "first"; LuaValue.NIL }, HandlerOptions(priority = 10))
        bus.on("t:c", handler { log += "deny"; LuaValue.FALSE }, HandlerOptions(priority = 5))
        bus.on("t:c", handler { log += "skipped"; LuaValue.NIL })
        bus.on("t:c", handler { log += "watcher"; LuaValue.NIL }, HandlerOptions(receiveCancelled = true))

        assertFalse(bus.emit("t:c", LuaValue.NONE))
        assertEquals(listOf("first", "deny", "watcher"), log)
    }

    @Test
    fun `a non-cancellable built-in event cannot be cancelled by writing e cancelled`() {
        val bus = EventBus("", builtins)
        val log = mutableListOf<String>()
        bus.on("player.join", handler { args ->
            args.checktable(1).rawset("cancelled", LuaValue.TRUE)
            LuaValue.NIL
        })
        bus.on("player.join", handler { log += "second"; LuaValue.NIL })

        val result = bus.post("player.join")
        assertFalse(result.cancelled, "a non-cancellable event was reported cancelled")
        assertEquals(listOf("second"), log, "a non-cancellable event skipped a handler")
    }

    // Invariant 6: EventBus.kt:195-204 (fail closed for cancellable built-ins, reported not propagated; a custom
    // event is only cancelled by `return false`).

    @Test
    fun `a throwing handler cancels a cancellable built-in, and dispatch still visits the rest`() {
        val bus = EventBus("", builtins)
        val log = mutableListOf<String>()
        bus.on("block.break", handler { throw LuaError("boom") })
        bus.on("block.break", handler { log += "audit"; LuaValue.NIL }, HandlerOptions(receiveCancelled = true))
        bus.on("block.break", handler { log += "skipped"; LuaValue.NIL })

        val (result, messages) = collectingErrors { bus.post("block.break") }
        assertTrue(result.cancelled, "a throwing handler did not fail the cancellable event closed")
        assertEquals(1, messages.size, "the failure was not reported exactly once")
        // Iteration continued: the receiveCancelled handler ran, the default one was skipped by the cancellation.
        assertEquals(listOf("audit"), log)
    }

    @Test
    fun `a throwing handler does not cancel a custom event and the other handlers still run`() {
        val bus = EventBus("", noBuiltins)
        val log = mutableListOf<String>()
        bus.on("t:err", handler { throw LuaError("boom") })
        bus.on("t:err", handler { log += "second"; LuaValue.NIL })

        val (allowed, messages) = collectingErrors { bus.emit("t:err", LuaValue.NONE) }
        assertTrue(allowed, "only `return false` may cancel a custom event")
        assertEquals(1, messages.size, "the failure was not reported exactly once")
        assertEquals(listOf("second"), log)
    }

    // Invariant 7: EventBus.kt:161-165 (the no-listener path returns NONE without building or filling an event).

    @Test
    fun `post without listeners neither fills nor allocates an event result`() {
        val bus = EventBus("", builtins)
        var fills = 0

        val before = bus.post("block.break") { fills++ }
        assertEquals(0, fills, "fill ran although nobody listens")
        assertSame(EventResult.NONE, before, "the no-listener path allocated a result")
        assertNull(before.event)
        assertFalse(before.cancelled)

        val id = bus.on("block.break", handler())
        val withHandler = bus.post("block.break") { fills++ }
        assertEquals(1, fills, "fill did not run for a listener")
        assertNotNull(withHandler.event)

        // Same path once the last handler is gone again.
        assertTrue(bus.off(id))
        val after = bus.post("block.break") { fills++ }
        assertEquals(1, fills, "fill ran although the only handler was removed")
        assertSame(EventResult.NONE, after)
        assertNull(after.event)
    }

    // Invariant 8: EventBus.kt:127-133 (the `ns:name` predicate) and :172-178 (the catalog check first, then
    // requireCustom, in both on() and emit()).

    @Test
    fun `a colon rule accepts only two non-empty parts, and the catalog check wins`() {
        val bus = EventBus("", noBuiltins)
        for (name in listOf("", "no-colon", ":name", "name:", ":")) {
            assertFailsWith<LuaError>(name) { bus.on(name, handler()) }
            assertFailsWith<LuaError>(name) { bus.emit(name, LuaValue.NONE) }
        }
        assertEquals(emptyMap<String, Int>(), bus.stats(), "a rejected name registered a handler")

        // Anything with a colon between two non-empty parts is a custom event name.
        for (name in listOf("a:b", "a:b:c", "ns:with_underscore", "a:1")) {
            val id = bus.on(name, handler())
            assertTrue(bus.hasHandlers(name), name)
            assertTrue(bus.off(id), name)
        }
        assertEquals(emptyMap<String, Int>(), bus.stats())
    }

    @Test
    fun `a built-in whose name looks namespaced is accepted by on and refused by emit`() {
        val catalog = EventCatalog(listOf(EventDef("my:event", true)))
        val bus = EventBus("", catalog)
        val id = bus.on("my:event", handler())
        assertTrue(bus.hasHandlers("my:event"))

        val error = assertFailsWith<LuaError> { bus.emit("my:event", LuaValue.NONE) }
        assertTrue(error.message!!.contains("built-in event"), error.message)
        assertTrue(bus.off(id))
    }

    // Invariant 9: EventBus.kt:264-268 (the cancellable check precedes the finished check) and :274 (the reason).

    @Test
    fun `cancel throws for a non-cancellable event, even once dispatch finished`() {
        val bus = EventBus("", builtins)
        lateinit var e: LuaTable
        bus.on("player.join", handler { args -> e = args.checktable(1); LuaValue.NIL })
        bus.post("player.join")

        val error = assertFailsWith<LuaError> { e.get("cancel").call(e) }
        assertTrue(error.message!!.contains("cannot be cancelled"), error.message)
    }

    @Test
    fun `cancel throws once the event finished`() {
        val bus = EventBus("", builtins)
        lateinit var e: LuaTable
        bus.on("block.break", handler { args -> e = args.checktable(1); LuaValue.NIL })
        val result = bus.post("block.break")
        assertFalse(result.cancelled)

        val error = assertFailsWith<LuaError> { e.get("cancel").call(e) }
        assertTrue(error.message!!.contains("already happened"), error.message)
        assertFalse(e.rawget("cancelled").toboolean(), "the refused cancel still marked the event cancelled")
    }

    @Test
    fun `cancel without a reason leaves the result reason null`() {
        val bus = EventBus("", builtins)
        bus.on("block.break", handler { args ->
            val e = args.checktable(1)
            e.get("cancel").call(e)
            LuaValue.NIL
        })

        val result = bus.post("block.break")
        assertTrue(result.cancelled)
        assertNull(result.reason)
    }
}
