package ru.pyxiion.ignis

import ru.pyxiion.ignis.api.RefLib
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatLuaTest {
    private val state: LuaState = JsePlatform.standardState()

    private val refs = RefLib { what, text -> throw AssertionError("$what: $text") }

    private fun format(): LuaValue {
        state.globals.set("ref", refs.module)
        run("function require(name) assert(name == 'core:ref'); return ref end")
        val source = javaClass.getResource("/format.lua")!!.readText()
        return state.load(source, "format.lua").call()
    }

    private fun run(chunk: String): LuaValue = state.load(chunk, "t").call()

    @Test
    fun `dotted paths and plain text`() {
        state.globals.set("format", format())
        val r = run("""return format("Hi {p.name}, you have {n}!")({p = {name = "Ann"}, n = 3})""")
        assertEquals("Hi Ann, you have 3!", r.tojstring())
    }

    @Test
    fun `expressions see the arguments`() {
        state.globals.set("format", format())
        val r = run("""return format("{n * 2}/{n + 1}")({n = 5})""")
        assertEquals("10/6", r.tojstring())
    }

    @Test
    fun `each render uses its own arguments`() {
        state.globals.set("format", format())
        run("f = format('{n * 2}')")
        assertEquals("2", run("return f({n = 1})").tojstring())
        assertEquals("8", run("return f({n = 4})").tojstring())
    }

    @Test
    fun `rendering does not compile anything`() {
        state.globals.set("format", format())
        run("f = format('{n * 2} {n}')")
        run("loads = 0; local real = load; load = function(...) loads = loads + 1 return real(...) end")
        repeat(3) { run("return f({n = 1})") }
        assertEquals(0, run("return loads").toint())
    }

    @Test
    fun `template is cached by pattern`() {
        state.globals.set("format", format())
        assertEquals("true", run("return tostring(format('{n * 2}') == format('{n * 2}'))").tojstring())
    }

    @Test
    fun `brace escapes`() {
        state.globals.set("format", format())
        assertEquals("{n} = 3 }", run("""return format("{{n}} = {n} }}")({n = 3})""").tojstring())
    }

    @Test
    fun `refs and functions unwrap at every path segment`() {
        state.globals.set("format", format())
        val r = run(
            """
            local p = ref.new({ name = ref.new("Ann"), hp = function() return 7 end })
            return format("{p.name}/{p.hp}/{n}")({ p = p, n = ref.new(2) })
            """.trimIndent()
        )
        assertEquals("Ann/7/2", r.tojstring())
    }

    @Test
    fun `expressions read refs`() {
        state.globals.set("format", format())
        assertEquals("10", run("return format('{n * 2}')({ n = ref.new(5) })").tojstring())
    }

    @Test
    fun `computed tracks only what placeholders read`() {
        state.globals.set("format", format())
        val r = run(
            """
            local a, b = ref.new(1), ref.new(1)
            local c = format.computed("a={a} b={b.x}", { a = a, b = { x = b } })
            local seen = {}
            c:watch(function(new) seen[#seen + 1] = new end)
            a:set(2); b:set(5)
            local lit = format.computed("plain")
            assert(ref.isRef(lit) and lit:get() == "plain")
            assert(not pcall(c.set, c, "x"), "computed is read-only")
            return table.concat(seen, "|")
            """.trimIndent()
        )
        assertEquals("a=2 b=1|a=2 b=5", r.tojstring())
    }

    @Test
    fun `an expression may render the same template again`() {
        state.globals.set("format", format())
        val r = run(
            """
            local f
            f = format("{n}[{inner()}]")
            return f({ n = 1, inner = function() return "x" end })
            """.trimIndent()
        )
        assertEquals("1[x]", r.tojstring())
        // a nested render of the same compiled expression keeps its own arguments
        val nested = run(
            """
            local f = format("{g(n)}")
            local args
            args = { n = 1, g = function(k) if k < 3 then return f({ n = k + 1, g = args.g }) .. k end return "end" .. k end }
            return f(args)
            """.trimIndent()
        )
        assertEquals("end3" + "2" + "1", nested.tojstring())
    }

    @Test
    fun `positional placeholders`() {
        state.globals.set("format", format())
        assertEquals("b a", run("""return format("{} {}")({ "b", "a" })""").tojstring())
        assertEquals("a killed b", run("""return format("{2} killed {1}")({ "b", "a" })""").tojstring())
        assertEquals("x=1 y", run("""return format("x={n} {}")({ "y", n = 1 })""").tojstring())
        assertEquals("7!", run("""return format("{}!")({ ref.new(7) })""").tojstring())
    }

    @Test
    fun `positional mistakes fail when the template is compiled`() {
        state.globals.set("format", format())
        run("assert(not pcall(format, '{} {1}'), 'mixed')")
        run("assert(not pcall(format, '{1} {}'), 'mixed')")
        run("assert(not pcall(format, '{0}'), 'zero')")
    }

    @Test
    fun `computed tracks positional args`() {
        state.globals.set("format", format())
        val r = run(
            """
            local kit = ref.new("archer")
            local c = format.computed("Kit: {}", { kit })
            kit:set("warrior")
            return c:get()
            """.trimIndent()
        )
        assertEquals("Kit: warrior", r.tojstring())
    }
}
