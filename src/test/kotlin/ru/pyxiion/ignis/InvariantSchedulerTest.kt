package ru.pyxiion.ignis

import ru.pyxiion.luanova.vm2.LuaState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pins the `Scheduler` contract: tick accounting, delay/interval coercion, cancellation, id recycling and the
 * per-tick cap. Callbacks are plain [luaVarFunctionNil] bridges, so no Lua script has to run.
 */
class InvariantSchedulerTest {

    private fun newScheduler(): Scheduler {
        val state = LuaState()
        return Scheduler { state }
    }

    @Test
    fun `a repeating task fires once per tick and never twice in the same tick`() {
        // Fresh scheduler per case: the traced list then belongs to exactly one repeating task.
        val simple = newScheduler()
        val simpleFires = mutableListOf<Long>()
        val simpleCallback = luaVarFunctionNil { simpleFires.add(simple.currentTick) }
        simple.scheduleRepeating(0, 1, simpleCallback)
        simple.tick()
        assertEquals(listOf(1L), simpleFires, "fired once in the tick, not again inside it")
        simple.tick()
        assertEquals(listOf(1L, 2L), simpleFires, "one fire per tick")

        // Scheduler at tick 5, then a repeat that is due immediately: when the next tick runs it is one tick late.
        // Re-arming from `was due + interval` alone would land back on the current tick and fire it a second time in
        // that very tick; only max(was due, now + 1) keeps it to one fire.
        val late = newScheduler()
        repeat(5) { late.tick() }
        assertEquals(5L, late.currentTick)
        val lateFires = mutableListOf<Long>()
        val lateCallback = luaVarFunctionNil { lateFires.add(late.currentTick) }
        late.scheduleRepeating(0, 1, lateCallback)
        late.tick()
        assertEquals(listOf(6L), lateFires, "one fire for the late repeat, not two in one tick")
        late.tick()
        assertEquals(listOf(6L, 7L), lateFires, "and once per following tick")

        // A long interval does not fire again on the next tick.
        val slow = newScheduler()
        val slowFires = mutableListOf<Long>()
        val slowCallback = luaVarFunctionNil { slowFires.add(slow.currentTick) }
        slow.scheduleRepeating(0, 1_000_000, slowCallback)
        slow.tick()
        assertEquals(listOf(1L), slowFires)
        slow.tick()
        assertEquals(listOf(1L), slowFires, "a long interval skips the next tick")
    }

    @Test
    fun `a negative or zero delay fires on the next tick instead of at schedule time`() {
        val scheduler = newScheduler()
        val fired = mutableListOf<String>()

        scheduler.schedule(0, luaVarFunctionNil { fired.add("zero") })
        scheduler.schedule(-5, luaVarFunctionNil { fired.add("negative") })

        assertEquals(emptyList(), fired, "schedule() must not run the callback")
        assertEquals(2, scheduler.pendingCount())
        scheduler.tick()
        assertEquals(setOf("zero", "negative"), fired.toSet())
        assertEquals(2, fired.size, "each task fires once")
        assertEquals(0, scheduler.pendingCount())

        // The delay is counted from the schedule call: due at tick 2, so it misses the first tick.
        val deferred = newScheduler()
        val deferredFires = mutableListOf<Long>()
        deferred.schedule(2, luaVarFunctionNil { deferredFires.add(deferred.currentTick) })
        deferred.tick()
        assertEquals(emptyList(), deferredFires, "not due on the first tick")
        deferred.tick()
        assertEquals(listOf(2L), deferredFires, "due two ticks after scheduling")
    }

    @Test
    fun `a zero or negative repeat interval is coerced to one tick`() {
        val scheduler = newScheduler()
        val firedAt = mutableListOf<Long>()
        val callback = luaVarFunctionNil { firedAt.add(scheduler.currentTick) }

        scheduler.scheduleRepeating(-1, 0, callback)
        scheduler.scheduleRepeating(-1, -3, callback)
        repeat(3) { scheduler.tick() }

        // An interval of 0 would leave `interval > 0` false on re-arming and the task would fire only once.
        assertEquals(listOf(1L, 1L, 2L, 2L, 3L, 3L), firedAt.sorted())
    }

    @Test
    fun `cancel reports unknown and pending ids truthfully and excludes cancelled tasks from pendingCount`() {
        val scheduler = newScheduler()
        var fired = 0

        assertFalse(scheduler.cancel(7), "unknown id")
        val oneShot = scheduler.schedule(5, luaVarFunctionNil { fired++ })
        assertTrue(scheduler.cancel(oneShot))
        assertFalse(scheduler.cancel(oneShot), "already cancelled")
        assertEquals(0, scheduler.pendingCount(), "cancelled but undrained id is not pending")
        repeat(6) { scheduler.tick() }
        assertEquals(0, fired)
        assertEquals(0, scheduler.pendingCount())

        val repeatFiredAt = mutableListOf<Long>()
        val repeat = scheduler.scheduleRepeating(0, 1, luaVarFunctionNil { repeatFiredAt.add(scheduler.currentTick) })
        scheduler.tick()
        assertEquals(1, repeatFiredAt.size)
        assertTrue(scheduler.cancel(repeat), "a re-armed repeat is pending again")
        assertEquals(0, scheduler.pendingCount())
        repeat(4) { scheduler.tick() }
        assertEquals(1, repeatFiredAt.size, "a cancelled repeat must not re-fire")
    }

    @Test
    fun `cancelling an already polled task is a no-op and a recycled id still runs`() {
        val scheduler = newScheduler()
        val fired = mutableListOf<String>()

        val id = scheduler.schedule(0, luaVarFunctionNil { fired.add("first") })
        assertEquals(0, id)
        scheduler.tick()
        assertEquals(listOf("first"), fired)
        assertFalse(scheduler.cancel(id), "the task already ran")
        assertEquals(0, scheduler.pendingCount())

        // Cancelled but still queued, so its id sits in `cancelledIds` until the drain reaches it.
        val cancelled = scheduler.schedule(5, luaVarFunctionNil { fired.add("cancelled") })
        assertEquals(1, cancelled)
        assertTrue(scheduler.cancel(cancelled))
        assertEquals(0, scheduler.pendingCount())

        // clear() throws the queue away, resets nextId and must drop the cancelled id with it.
        scheduler.clear()
        assertEquals(0, scheduler.pendingCount())

        // The next two schedules get ids 0 and 1 again. Id 1 is the cancelled one: a stale `cancelledIds` entry would
        // make the drain skip it silently.
        val recycledZero = scheduler.schedule(0, luaVarFunctionNil { fired.add("recycled-0") })
        val recycledOne = scheduler.schedule(0, luaVarFunctionNil { fired.add("recycled-1") })
        assertEquals(0, recycledZero)
        assertEquals(1, recycledOne)
        scheduler.tick()
        // Same fire tick for both, so only the set is fixed; neither may be skipped.
        assertEquals(setOf("first", "recycled-0", "recycled-1"), fired.toSet())
        assertEquals(3, fired.size)
        assertEquals(0, scheduler.pendingCount())
    }

    @Test
    fun `cancelling a task already drained into the current tick does not stop or revive it`() {
        val scheduler = newScheduler()
        val events = mutableListOf<String>()
        var cancelResult: Boolean? = null
        var targetId = -1

        // Both are due in the same tick, so both leave the queue before either callback runs.
        val canceller = scheduler.schedule(0, luaVarFunctionNil {
            events.add("canceller")
            cancelResult = scheduler.cancel(targetId)
        })
        targetId = scheduler.schedule(0, luaVarFunctionNil { events.add("target") })

        scheduler.tick()

        // The id is no longer in the queue: cancel reports false and must not mark it.
        assertEquals(false, cancelResult)
        assertEquals(setOf("canceller", "target"), events.toSet())
        assertEquals(2, events.size)
        assertFalse(scheduler.cancel(targetId))
        assertFalse(scheduler.cancel(canceller))
        assertEquals(0, scheduler.pendingCount())
    }

    @Test
    fun `the per-tick cap defers due tasks to the following tick instead of dropping them`() {
        val scheduler = newScheduler()
        var ran = 0
        val callback = luaVarFunctionNil { ran++ }

        repeat(1100) { scheduler.schedule(0, callback) }
        assertEquals(1100, scheduler.pendingCount())

        scheduler.tick()
        assertEquals(1024, ran)
        assertEquals(76, scheduler.pendingCount())

        scheduler.tick()
        assertEquals(1100, ran)
        assertEquals(0, scheduler.pendingCount())
    }

    @Test
    fun `a throwing callback does not stop the other tasks due in the same tick`() {
        val scheduler = newScheduler()
        scheduler.tick() // currentTick = 1
        val events = mutableListOf<String>()

        scheduler.schedule(0, luaVarFunctionNil { events.add("before") })
        scheduler.schedule(0, luaVarFunctionNil {
            events.add("thrower")
            throw IllegalStateException("boom")
        })
        scheduler.schedule(0, luaVarFunctionNil {
            events.add("error-thrower")
            throw StackOverflowError("deep recursion in script code")
        })
        // fireAtTick 2 sorts after the three above, but it is still <= currentTick 2, so it drains into the same tick.
        scheduler.schedule(1, luaVarFunctionNil { events.add("after-1") })
        scheduler.schedule(1, luaVarFunctionNil { events.add("after-2") })

        scheduler.tick() // currentTick = 2: all five are due

        // A try/catch around the whole loop would stop at the first thrower.
        assertEquals(
            setOf("before", "thrower", "error-thrower", "after-1", "after-2"),
            events.toSet()
        )
        assertEquals(5, events.size)
        assertEquals(0, scheduler.pendingCount())
    }

    @Test
    fun `currentTick starts at zero and advances by exactly one per tick`() {
        val scheduler = newScheduler()
        assertEquals(0L, scheduler.currentTick)
        repeat(5) { i ->
            scheduler.tick()
            assertEquals(i + 1L, scheduler.currentTick)
        }
    }
}
