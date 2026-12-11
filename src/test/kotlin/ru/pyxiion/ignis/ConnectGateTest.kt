package ru.pyxiion.ignis

import ru.pyxiion.ignis.api.ConnectGateState
import ru.pyxiion.ignis.events.GlobalEvents
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The pure gate rules: the deadline covers the whole dialog flow and never moves. */
class ConnectGateTest {

    @Test
    fun `the deadline starts when the first dialog is sent`() {
        val s = ConnectGateState()
        assertFalse(s.expired(0))
        s.activate(nowMillis = 1_000)
        assertFalse(s.expired(1_000 + ConnectGateState.TIMEOUT_MS - 1))
        assertTrue(s.expired(1_000 + ConnectGateState.TIMEOUT_MS))
    }

    @Test
    fun `a follow-up does not move the deadline`() {
        val s = ConnectGateState()
        s.activate(nowMillis = 1_000)
        val deadline = s.deadlineMillis
        s.activate(nowMillis = 500_000)
        assertEquals(deadline, s.deadlineMillis)
    }

    @Test
    fun `player connect is a cancellable built-in event`() {
        val def = GlobalEvents.CATALOG.def("player.connect")
        assertEquals(true, def?.cancellable)
    }
}
