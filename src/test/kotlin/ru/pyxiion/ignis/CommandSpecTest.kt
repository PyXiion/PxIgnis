package ru.pyxiion.ignis

import ru.pyxiion.ignis.api.RefLib
import ru.pyxiion.ignis.commands.CommandCooldowns
import ru.pyxiion.ignis.commands.CommandSpec
import ru.pyxiion.ignis.commands.LuaSuggestions
import ru.pyxiion.ignis.commands.asCommandFailure
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaThread
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The `register { ... }` table: fields, inheritance, registration-time errors; cooldowns, suggestions, `ctx:fail`. */
class CommandSpecTest {
    private val state: LuaState = JsePlatform.standardState()

    /** Parsing [chunk] must fail with a message that contains [fragment]. */
    private fun assertRejects(chunk: String, fragment: String, parent: CommandSpec? = null) {
        val message = assertFailsWith<IllegalArgumentException>(chunk) { state.specOf(chunk, parent) }.message!!
        assertTrue(message.contains(fragment), message)
    }

    @Test
    fun `fields of a top level command`() {
        val spec = state.specOf("""{ "kick <target:player> [<reason:text>]", permission = "px.mod", aliases = { "boot" }, cooldown = 5, run = function() end }""")
        assertEquals("kick <target:player> [<reason:text>]", spec.syntax)
        assertEquals("px.mod", spec.permission)
        assertEquals(listOf("boot"), spec.aliases)
        assertEquals(5.0, spec.cooldown)
        assertEquals(2, spec.variants.size)
        assertNotNull(spec.run)
        assertEquals(false, spec.anySource)
        assertEquals(mapOf("target" to "player", "reason" to "text"), spec.argTypes)
    }

    @Test
    fun `no permission means everyone`() {
        assertNull(state.specOf("""{ "cmd" }""").permission)
    }

    @Test
    fun `subcommands inherit permission cooldown anySource and aliases`() {
        val parent = state.specOf("""{ "arena", permission = "px.admin", cooldown = 3, anySource = true, aliases = { "a" } }""")
        val sub = state.specOf("""{ "pos1", run = function() end }""", parent)
        assertEquals("arena pos1", sub.syntax)
        assertEquals("px.admin", sub.permission)
        assertEquals(3.0, sub.cooldown)
        assertTrue(sub.anySource)
        assertEquals(listOf("a"), sub.aliases)
    }

    @Test
    fun `a subcommand overrides inherited values`() {
        val parent = state.specOf("""{ "arena", permission = "px.admin", cooldown = 3, anySource = true }""")
        val open = state.specOf("""{ "join", permission = false }""", parent)
        assertNull(open.permission)
        val own = state.specOf("""{ "stats", permission = "px.stats", cooldown = 0, anySource = false }""", parent)
        assertEquals("px.stats", own.permission)
        assertEquals(0.0, own.cooldown)
        assertEquals(false, own.anySource)
    }

    @Test
    fun `nested subcommands build the full syntax`() {
        val arena = state.specOf("""{ "arena" }""")
        val team = state.specOf("""{ "team" }""", arena)
        val join = state.specOf("""{ "join <name:word>" }""", team)
        assertEquals("arena team join <name:word>", join.syntax)
    }

    @Test
    fun `registration errors`() {
        assertRejects("""{ "cmd <a:nope>" }""", "nope")
        assertRejects("""{ "cmd <a:int> <a:int>" }""", "more than once")
        assertRejects("""{ "cmd [a:int] <b:int>" }""", "cannot follow optional")
        assertRejects("""{ "cmd <a:text> tail" }""", "text")
        assertRejects("""{ "cmd <a:text> <b:int>" }""", "text")
        assertRejects("""{ "cmd <a:int(3,1)>" }""", "min")
        assertRejects("""{ "<a:int>" }""", "literal")
        assertRejects("""{ }""", "syntax")
        assertRejects("""{ "cmd", runn = 1 }""", "unknown field 'runn'")
        assertRejects("""{ "cmd", "extra" }""", "[2]")
        assertRejects("""{ "cmd", run = 5 }""", "run")
        assertRejects("""{ "cmd", permission = true }""", "permission")
        assertRejects("""{ "cmd", cooldown = -1 }""", "cooldown")
        assertRejects("""{ "cmd", anySource = "yes" }""", "anySource")
        assertRejects("""{ "cmd", aliases = { "two words" } }""", "single word")
        assertRejects("""{ "cmd", aliases = { "cmd" } }""", "duplicate")
    }

    @Test
    fun `argument clash inside the combined syntax of a subcommand`() {
        val parent = state.specOf("""{ "arena <id:int>" }""")
        assertRejects("""{ "x <id:word>" }""", "more than once", parent)
    }

    @Test
    fun `aliases are rejected on a subcommand and a sub needs a literal first`() {
        val parent = state.specOf("""{ "arena" }""")
        assertRejects("""{ "pos1", aliases = { "p" } }""", "aliases", parent)
        assertRejects("""{ "<n:int>" }""", "literal", parent)
    }

    @Test
    fun `suggest keys must name arguments and sources must be valid`() {
        assertRejects("""{ "kit <name:word>", suggest = { nope = { "a" } } }""", "nope")
        assertRejects("""{ "kit <name:word>", suggest = { name = 5 } }""", "suggest.name")
        val spec = state.specOf("""{ "kit <name:word>", suggest = { name = { "knight", "archer" } } }""")
        assertEquals(setOf("name"), spec.suggest.keys)
    }

    @Test
    fun `command failure survives a coroutine`() {
        state.installFail()
        val thread = LuaThread(state, state.load("local x = 1; fail('nope')", "t").checkfunction())
        val result = thread.resume(LuaValue.NONE)
        assertTrue(!result.arg1().toboolean())
        val failure = thread.lastError.asCommandFailure()
        assertNotNull(failure)
        assertEquals("nope", failure.text)
    }

    @Test
    fun `other errors are not command failures`() {
        val thread = LuaThread(state, state.load("error('boom')", "t").checkfunction())
        thread.resume(LuaValue.NONE)
        assertNull(thread.lastError.asCommandFailure())
        assertNull(LuaError("x").asCommandFailure())
    }

    @Test
    fun `a failure caught by pcall stays a Lua error value`() {
        state.installFail("soft")
        val message = state.load("local ok, e = pcall(fail); return tostring(ok) .. ':' .. tostring(e)", "t").call().tojstring()
        assertTrue(message.startsWith("false:") && message.contains("soft"), message)
    }

    @Test
    fun `cooldown is per player and per command`() {
        var now = 1_000L
        val cooldowns = CommandCooldowns { now }
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        val cmd = Any()
        assertEquals(0, cooldowns.acquire(cmd, a, 5.0))
        assertEquals(5000, cooldowns.acquire(cmd, a, 5.0))
        assertEquals(0, cooldowns.acquire(cmd, b, 5.0))
        assertEquals(0, cooldowns.acquire(Any(), a, 5.0))
        now += 2_000
        assertEquals(3000, cooldowns.acquire(cmd, a, 5.0))
        now += 3_000
        assertEquals(0, cooldowns.acquire(cmd, a, 5.0))
        assertEquals(0, cooldowns.acquire(cmd, a, 0.0))
        cooldowns.clear()
        assertEquals(0, cooldowns.acquire(cmd, b, 5.0))
    }

    @Test
    fun `suggestion sources are checked Ref first then function then list`() {
        state.installRef()
        val ref = state.load("return ref.new({ 'x', 'y' })", "t").call()
        assertTrue(ref is RefLib.Ref)
        assertEquals(listOf("x", "y"), LuaSuggestions.evaluate(ref) { error("a Ref is never called") })

        val fn = state.load("return function(ctx) return { 'f', 7, 'g' } end", "t").call()
        var seen: LuaValue? = null
        assertEquals(listOf("f", "7", "g"), LuaSuggestions.evaluate(fn) { f -> seen = f; f.call(LuaValue.NIL) })
        assertNotNull(seen)

        val list = state.tableOf("""{ "knight", "archer" }""")
        assertEquals(listOf("knight", "archer"), LuaSuggestions.evaluate(list) { error("not a function") })
    }

    @Test
    fun `empty or non list results suggest nothing`() {
        assertTrue(LuaSuggestions.evaluate(state.tableOf("{}")) { error("no") }.isEmpty())
        val fn = state.load("return function() return nil end", "t").call()
        assertTrue(LuaSuggestions.evaluate(fn) { it.call() }.isEmpty())
        val str = state.load("return function() return 'abc' end", "t").call()
        assertTrue(LuaSuggestions.evaluate(str) { it.call() }.isEmpty())
    }

    @Test
    fun `permission false is inherited through two levels`() {
        val root = state.specOf("""{ "arena", permission = "px.admin" }""")
        val team = state.specOf("""{ "team", permission = false }""", root)
        val join = state.specOf("""{ "join" }""", team)
        assertEquals("px.admin", root.permission)
        assertNull(team.permission)
        assertNull(join.permission)
        assertEquals("px.stats", state.specOf("""{ "stats", permission = "px.stats" }""", join).permission)
    }

    @Test
    fun `description children and root`() {
        val root = state.specOf("""{ "arena", description = "Arena" }""")
        val sub = state.specOf("""{ "join", description = "Join" }""", root)
        assertEquals("Arena", root.description)
        assertEquals("Join", sub.description)
        assertTrue(sub.root === root)
        assertRejects("""{ "cmd", description = "a\nb" }""", "description")
        assertRejects("""{ "cmd", description = 5 }""", "description")
    }

    @Test
    fun `no subcommand under optional arguments`() {
        val parent = state.specOf("""{ "stats [<t:player>]" }""")
        assertRejects("""{ "reset" }""", "optional", parent)
    }

    @Test
    fun `argument and syntax validation`() {
        assertRejects("""{ "cmd <my arg:int>" }""", "must match")
        assertRejects("""{ "cmd [<a:int]" }""", "must match")
        assertRejects("""{ "cmd a>b" }""", "Literal")
        assertRejects("""{ "cmd <m:choice=a,b>", suggest = { m = { "a" } } }""", "choice")
        assertRejects("""{ "cmd", permission = "" }""", "non-empty")
        assertRejects("""{ "cmd <a:choice=1,2,3,4,5,6,7,8,9,10,11,12> <b:choice=1,2,3,4,5,6,7,8,9,10,11,12>" }""", "variants")
        assertRejects("""{ "cmd <a:choice=x<y,z>" }""", "choice option")
        assertRejects("""{ "cmd <a:float>" }""", "float")
    }

    @Test
    fun `cooldown gate refuses non players before parsing and charges after parsing`() {
        val cooldowns = CommandCooldowns { 0L }
        val handle = Any()
        val player = UUID.randomUUID()
        var parsed = 0

        // no player and no anySource: refused, arguments not parsed, nothing charged
        assertTrue(cooldowns.enter(handle, null, false, 5.0) { parsed++ } is CommandCooldowns.Entry.NotPlayer)
        assertEquals(0, parsed)

        // a failed argument costs nothing
        assertFailsWith<IllegalStateException> { cooldowns.enter(handle, player, false, 5.0) { error("bad selector") } }
        val first = cooldowns.enter(handle, player, false, 5.0) { "args" }
        assertTrue(first is CommandCooldowns.Entry.Go)

        // charged now; a second call is blocked and does not restart the timer
        val blocked = cooldowns.enter(handle, player, false, 5.0) { "args" }
        assertEquals(5000, (blocked as CommandCooldowns.Entry.Blocked).remainingMillis)

        // ctx:fail refunds
        first.refund()
        assertTrue(cooldowns.enter(handle, player, false, 5.0) { "args" } is CommandCooldowns.Entry.Go)
    }

    @Test
    fun `cooldown gate is per handle and skips sources without a player`() {
        val cooldowns = CommandCooldowns { 0L }
        val player = UUID.randomUUID()
        assertTrue(cooldowns.enter("join", player, false, 5.0) { 1 } is CommandCooldowns.Entry.Go)
        assertTrue(cooldowns.enter("pos1", player, false, 5.0) { 1 } is CommandCooldowns.Entry.Go)
        assertTrue(cooldowns.enter("join", player, false, 5.0) { 1 } is CommandCooldowns.Entry.Blocked)
        repeat(3) { assertTrue(cooldowns.enter("join", null, true, 5.0) { 1 } is CommandCooldowns.Entry.Go) }
        cooldowns.clear()
        assertTrue(cooldowns.enter("join", player, false, 5.0) { 1 } is CommandCooldowns.Entry.Go)
    }

    @Test
    fun `a handle without run and without subcommands is reported`() {
        val lonely = state.specOf("""{ "lonely" }""")
        val group = state.specOf("""{ "group" }""")
        group.children.add(state.specOf("""{ "x", run = function() end }""", group))
        val runnable = state.specOf("""{ "runs", run = function() end }""")
        val problems = CommandSpec.emptyGroups(listOf(lonely, group))
        assertEquals(1, problems.size)
        assertTrue(problems.single().contains("/lonely") && problems.single().contains("subcommands"))
        assertTrue(CommandSpec.emptyGroups(listOf(group)).isEmpty())
        assertNotNull(runnable.run)
    }
}
