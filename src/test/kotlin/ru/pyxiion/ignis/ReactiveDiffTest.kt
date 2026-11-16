package ru.pyxiion.ignis

import ru.pyxiion.ignis.api.RefLib
import ru.pyxiion.ignis.api.util.Reactive
import ru.pyxiion.luanova.vm2.LuaValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The per-slot diff behind a `lines` Ref: only changed slots are resent, a length change resets. */
class ReactiveDiffTest {
    @Test
    fun `same length lists only the changed slots`() {
        assertEquals(listOf(1), Reactive.diff(listOf("a", "b", "c"), listOf("a", "x", "c")))
        assertEquals(emptyList(), Reactive.diff(listOf("a"), listOf("a")))
    }

    @Test
    fun `a length change resets`() {
        assertNull(Reactive.diff(listOf("a"), listOf("a", "b")))
        assertNull(Reactive.diff(listOf("a", "b"), emptyList()))
    }

    @Test
    fun `values convert to text for the text slots`() {
        assertEquals("", Reactive.textOf(LuaValue.NIL))
        assertEquals("7", Reactive.textOf(LuaValue.valueOf(7)))
        val table = LuaValue.tableOf()
        table.set(1, LuaValue.valueOf("a"))
        table.set(2, LuaValue.valueOf(2))
        assertEquals(listOf("a", "2"), Reactive.texts(table))
        assertEquals(emptyList(), Reactive.texts(LuaValue.valueOf("x")))
    }

    @Test
    fun `a binding ends with the RefLib it registered in`() {
        val lib = RefLib { what, text -> throw AssertionError("$what: $text") }
        val bound = Reactive("test") { lib }
        val source = lib.newRef(LuaValue.valueOf("a"))
        val seen = ArrayList<String>()
        bound.text("title", source) { seen.add(it) }
        val lines = lib.newRef(LuaValue.tableOf())
        bound.lineTable(lines, { _, s -> seen.add("line $s") }, { seen.add("commit") })
        assertEquals(listOf("a", "commit"), seen)

        lib.disposeAll() // what rebuilding the environment does with the previous state's RefLib
        setRef(lib, source, "b")
        assertEquals(listOf("a", "commit"), seen, "nothing fires after disposal")
    }

    private fun setRef(lib: RefLib, ref: RefLib.Ref, v: String) {
        ref.get("set").call(ref, LuaValue.valueOf(v))
    }
}
