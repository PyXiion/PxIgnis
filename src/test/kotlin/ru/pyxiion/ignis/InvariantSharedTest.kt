package ru.pyxiion.ignis

import ru.pyxiion.ignis.parallel.SharedChannel
import ru.pyxiion.ignis.parallel.SharedLib
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The thread-safety and encoding contracts of [SharedChannel] and [SharedLib]. */
class InvariantSharedTest {

    @Test
    fun `a channel never exceeds its capacity`() {
        val channel = SharedChannel(2)
        assertTrue(channel.trySend("a"))
        assertTrue(channel.trySend("b"))
        assertFalse(channel.trySend("c"), "capacity 2 accepted a third item")
        assertEquals("a", channel.tryReceive())
        assertTrue(channel.trySend("c"), "a freed slot was not reused")
        assertEquals("b", channel.tryReceive())
        assertEquals("c", channel.tryReceive())
        assertNull(channel.tryReceive())
    }

    @Test
    fun `onItem on an empty channel does not call back until an item arrives`() {
        val channel = SharedChannel(2)
        var calls = 0
        channel.onItem { calls++ }
        assertEquals(0, calls, "onItem fired on an empty channel")
        channel.trySend("a")
        assertEquals(1, calls, "onItem did not fire exactly once for one item")
        assertEquals("a", channel.tryReceive())
        assertEquals(1, calls, "onItem fired again without a new item")
    }

    @Test
    fun `onSpace on a full channel calls back only on the next receive`() {
        val channel = SharedChannel(1)
        assertTrue(channel.trySend("a"))
        var calls = 0
        channel.onSpace { calls++ }
        assertEquals(0, calls, "onSpace fired while the channel was still full")
        assertEquals("a", channel.tryReceive())
        assertEquals(1, calls, "onSpace did not fire after a receive freed room")
        assertNull(channel.tryReceive())
        assertEquals(1, calls, "onSpace fired exactly once per blocked attempt")
    }

    @Test
    fun `a deferred listener runs after the lock is released`() {
        val channel = SharedChannel(1)
        assertTrue(channel.trySend("a"))
        var probeAccepted = false
        var probeExited = false
        channel.onSpace {
            // Needs the channel lock; if the receiver still held the lock this would block past the join.
            val probe = Thread { probeAccepted = channel.trySend("probe") }
            probe.start()
            probe.join(2000)
            probeExited = !probe.isAlive
        }
        assertEquals("a", channel.tryReceive())
        assertTrue(probeExited, "the listener was invoked while the channel lock was held")
        assertTrue(probeAccepted, "a send from another thread was rejected inside the listener")
    }

    @Test
    fun `FIFO order survives the listener path`() {
        val channel = SharedChannel(3)
        val notifications = mutableListOf<Int>()
        repeat(3) { i -> channel.onItem { notifications += i } }
        assertEquals(emptyList(), notifications, "onItem fired on an empty channel")
        repeat(3) { i -> assertTrue(channel.trySend("item $i")) }
        assertEquals(listOf(0, 1, 2), notifications, "deferred item listeners fired out of order")
        assertEquals("item 0", channel.tryReceive())
        assertEquals("item 1", channel.tryReceive())
        assertEquals("item 2", channel.tryReceive())
        assertNull(channel.tryReceive())
    }

    @Test
    fun `close delivers a pending item listener exactly once`() {
        val channel = SharedChannel(1)
        var calls = 0
        channel.onItem { calls++ }
        assertEquals(0, calls)
        channel.close()
        assertEquals(1, calls, "close did not deliver the pending onItem listener")
        channel.close()
        assertEquals(1, calls, "a second close delivered the listener again")
    }

    @Test
    fun `close delivers a pending space listener exactly once`() {
        val channel = SharedChannel(1)
        assertTrue(channel.trySend("a"))
        var calls = 0
        channel.onSpace { calls++ }
        assertEquals(0, calls)
        channel.close()
        assertEquals(1, calls, "close did not deliver the pending onSpace listener")
        channel.close()
        assertEquals(1, calls, "a second close delivered the listener again")
    }

    @Test
    fun `after close sends throw while buffered items drain before CLOSED`() {
        val channel = SharedChannel(2)
        assertTrue(channel.trySend("a"))
        assertTrue(channel.trySend("b"))
        channel.close()
        assertFailsWith<LuaError> { channel.trySend("c") }
        assertEquals("a", channel.tryReceive())
        assertEquals("b", channel.tryReceive())
        assertSame(SharedChannel.CLOSED, channel.tryReceive())
        assertSame(SharedChannel.CLOSED, channel.tryReceive())
        assertFailsWith<LuaError> { channel.trySend("d") }
    }

    @Test
    fun `sendBlocking on a full channel keeps the item once a receive frees room`() {
        val channel = SharedChannel(1)
        assertTrue(channel.trySend("a"))
        val failure = AtomicReference<Throwable?>(null)
        val finished = CountDownLatch(1)
        val producer = Thread {
            try {
                channel.sendBlocking("b")
            } catch (t: Throwable) {
                failure.set(t)
            } finally {
                finished.countDown()
            }
        }
        producer.start()
        assertEquals("a", channel.tryReceive())
        assertTrue(finished.await(2000, TimeUnit.MILLISECONDS), "sendBlocking never returned")
        producer.join(2000)
        assertFalse(producer.isAlive, "producer thread is still running")
        assertNull(failure.get(), "sendBlocking threw: ${failure.get()}")
        assertEquals("b", channel.tryReceive(), "the blocked item was lost")
        assertNull(channel.tryReceive())
    }

    @Test
    fun `receiveBlocking on a closed empty channel returns null`() {
        val channel = SharedChannel(1)
        channel.close()
        val result = AtomicReference<Any?>(SharedChannel.CLOSED)
        val reader = Thread { result.set(channel.receiveBlocking()) }
        reader.start()
        reader.join(2000)
        assertFalse(reader.isAlive, "receiveBlocking did not return")
        assertNull(result.get(), "receiveBlocking on a closed empty channel returned ${result.get()}")
    }

    @Test
    fun `encode accepts frozen tables and scalars`() {
        val frozen = LuaTable().apply {
            rawset(1, LuaValue.valueOf("x"))
            freeze()
        }
        assertSame(frozen, SharedLib.encode(frozen, "op"))
        val str = LuaValue.valueOf("s")
        assertSame(str, SharedLib.encode(str, "op"))
        val bool = LuaValue.valueOf(true)
        assertSame(bool, SharedLib.encode(bool, "op"))
        val num = LuaValue.valueOf(2.5)
        assertSame(num, SharedLib.encode(num, "op"))
    }

    @Test
    fun `encode rejects unfrozen tables, NaN, functions and nil`() {
        assertFailsWith<LuaError>("unfrozen table") { SharedLib.encode(LuaTable(), "op") }
        assertFailsWith<LuaError>("NaN number") { SharedLib.encode(LuaValue.valueOf(Double.NaN), "op") }
        assertFailsWith<LuaError>("function") { SharedLib.encode(luaVarFunction { LuaValue.NONE }, "op") }
        assertFailsWith<LuaError>("nil") { SharedLib.encode(LuaValue.NIL, "op") }
    }

    @Test
    fun `encodeKey accepts string number and boolean only`() {
        assertSame(LuaValue.valueOf("k"), SharedLib.encodeKey(LuaValue.valueOf("k"), "op"))
        assertEquals(3.0, SharedLib.encodeKey(LuaValue.valueOf(3), "op"))
        assertEquals(true, SharedLib.encodeKey(LuaValue.valueOf(true), "op"))
        assertFailsWith<LuaError>("nil key") { SharedLib.encodeKey(LuaValue.NIL, "op") }
        assertFailsWith<LuaError>("table key") { SharedLib.encodeKey(LuaTable(), "op") }
        assertFailsWith<LuaError>("NaN key") { SharedLib.encodeKey(LuaValue.valueOf(Double.NaN), "op") }
    }
}
