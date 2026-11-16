package ru.pyxiion.ignis

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.suggestion.SuggestionProvider
import ru.pyxiion.ignis.commands.CommandSpec
import ru.pyxiion.ignis.commands.CommandTrie
import ru.pyxiion.ignis.commands.LuaSuggestions
import ru.pyxiion.ignis.commands.SyntaxNode
import ru.pyxiion.ignis.commands.generateCommandPaths
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class Src(vararg val perms: String)

/** The command tree against a plain Brigadier dispatcher: permissions, shared nodes, atomicity, completions. */
class CommandTrieTest {
    private val trie = CommandTrie<Src> { source, permission -> permission in source.perms }
    private val ran = ArrayList<String>()
    private val state: LuaState = JsePlatform.standardState()

    private fun types(nodes: List<SyntaxNode>): Map<String, ArgumentType<*>> =
        nodes.filterIsInstance<SyntaxNode.Argument>().associate {
            it.name to (if (it.typeDef.startsWith("int")) IntegerArgumentType.integer() else StringArgumentType.word())
        }

    private fun entry(
        syntax: String,
        owner: Any,
        permission: String? = null,
        label: String = syntax,
        suggestions: Map<String, SuggestionProvider<Src>> = emptyMap(),
        help: Boolean = false,
    ): CommandTrie.Entry<Src> {
        val nodes = generateCommandPaths(syntax).single()
        return CommandTrie.Entry(
            nodes, owner, types(nodes), permission, { ran += label; 1 }, suggestions,
            grantsVisibility = !help, checksPermission = !help,
        )
    }

    /** A Brigadier dispatcher holding the commands of [t]. */
    private fun dispatcher(t: CommandTrie<Src> = trie): CommandDispatcher<Src> = CommandDispatcher<Src>().also { d ->
        t.build().values.forEach { d.root.addChild(it) }
    }

    /** The command's result, or null when the sender cannot reach or run it. */
    private fun run(source: Src, input: String): Int? = try {
        dispatcher().execute(input, source)
    } catch (_: CommandSyntaxException) {
        null
    }

    /** The completion texts [d] offers for [input] typed by [source]. */
    private fun completions(d: CommandDispatcher<Src>, input: String, source: Src = Src()): List<String> =
        d.getCompletionSuggestions(d.parse(input, source)).get().list.map { it.text }

    private fun suggest(source: Src, input: String): List<String> = completions(dispatcher(), input, source)

    /** [block] must throw, and the trie must be left as it was. */
    private fun assertAddRejected(block: () -> Unit) {
        assertFailsWith<IllegalArgumentException>(block = block)
    }

    /** Adds [syntax] whose `name` argument is suggested by the Lua [lua] source: a function, a list or a Ref. */
    private fun CommandTrie<Src>.addSuggested(syntax: String, lua: String, errors: MutableList<Throwable> = ArrayList()) {
        val nodes = generateCommandPaths(syntax).single()
        val source = state.load("return $lua", "t").call()
        val provider = LuaSuggestions.provider<Src>(
            "name", "word", source, nodes,
            read = { ctx, name ->
                if (name == "n") LuaValue.valueOf(IntegerArgumentType.getInteger(ctx, name)) else null
            },
            makeContext = { _, args, typed ->
                LuaTable().also { it.set("args", args); it.set("typed", LuaValue.valueOf(typed)) }
            },
            callFunction = { fn, ctx -> fn.call(ctx) },
            onError = { errors += it },
        )
        add(listOf(entry(syntax, Any(), suggestions = mapOf("name" to provider))))
    }

    @Test
    fun `open sub under a restricted parent does not open the parent`() {
        val arena = Any()
        trie.add(listOf(entry("arena", arena, "px.admin")))
        trie.add(listOf(entry("arena join", Any(), null)))
        assertEquals(1, run(Src(), "arena join"))
        assertEquals(null, run(Src(), "arena"))
        assertEquals(1, run(Src("px.admin"), "arena"))
    }

    @Test
    fun `restricted sub under an open parent keeps the parent open`() {
        trie.add(listOf(entry("arena", Any(), null)))
        trie.add(listOf(entry("arena pos1", Any(), "px.admin")))
        assertEquals(1, run(Src(), "arena"))
        assertEquals(null, run(Src(), "arena pos1"))
        assertEquals(1, run(Src("px.admin"), "arena pos1"))
    }

    @Test
    fun `a sub permission replaces the parent's for the sub only`() {
        trie.add(listOf(entry("arena", Any(), "px.admin")))
        trie.add(listOf(entry("arena stats", Any(), "px.stats")))
        assertEquals(1, run(Src("px.stats"), "arena stats"))
        assertEquals(null, run(Src("px.stats"), "arena"))
        assertEquals(null, run(Src("px.admin"), "arena stats"))
    }

    @Test
    fun `registrations sharing a node check their own permission`() {
        trie.add(listOf(entry("kick <a:word>", Any(), "px.x", "one")))
        trie.add(listOf(entry("kick <a:word> <b:int>", Any(), "px.y", "two")))
        assertEquals(null, run(Src("px.y"), "kick bob"))
        assertEquals(1, run(Src("px.x"), "kick bob"))
        assertEquals(null, run(Src("px.x"), "kick bob 3"))
        assertEquals(1, run(Src("px.y"), "kick bob 3"))
        assertEquals(listOf("one", "two"), ran)
    }

    @Test
    fun `variants of one handle share its permission`() {
        val owner = Any()
        trie.add(generateCommandPaths("kick <a:word> [<b:int>]").map { nodes ->
            CommandTrie.Entry<Src>(nodes, owner, types(nodes), "px.x", { 1 })
        })
        assertEquals(1, run(Src("px.x"), "kick bob 3"))
        assertEquals(1, run(Src("px.x"), "kick bob"))
        assertEquals(null, run(Src(), "kick bob"))
    }

    @Test
    fun `a prefix is visible when the sender may run anything beneath it`() {
        trie.add(listOf(entry("arena", Any(), null, help = true)))
        trie.add(listOf(entry("arena join", Any(), "px.join")))
        val node = dispatcher().root.getChild("arena")
        assertTrue(!node.canUse(Src()))
        assertTrue(node.canUse(Src("px.join")))
        assertEquals(1, run(Src("px.join"), "arena")) // generated help checks nothing itself
        assertEquals(null, run(Src(), "arena"))
    }

    @Test
    fun `add is atomic`() {
        trie.add(listOf(entry("keep", Any())))
        assertAddRejected {
            trie.add(listOf(entry("fresh", Any()), entry("keep", Any())))
        }
        assertEquals(setOf("keep"), trie.build().keys)
        assertEquals(1, run(Src(), "keep"))
    }

    @Test
    fun `a literal and an argument cannot share a name at one position`() {
        trie.add(listOf(entry("cmd x", Any())))
        assertAddRejected { trie.add(listOf(entry("cmd <x:int>", Any()))) }
        val other = CommandTrie<Src> { _, _ -> true }
        other.add(listOf(entry("cmd <x:int>", Any())))
        assertAddRejected { other.add(listOf(entry("cmd x", Any()))) }
    }

    @Test
    fun `one argument per position with one name and one type`() {
        trie.add(listOf(entry("cmd <a:int>", Any())))
        assertAddRejected { trie.add(listOf(entry("cmd <b:int>", Any()))) }
        assertAddRejected { trie.add(listOf(entry("cmd <a:word>", Any()))) }
        trie.add(listOf(entry("cmd <a:int> more", Any()))) // same name and type: shares the node
        assertEquals(1, run(Src(), "cmd 5 more"))
    }

    @Test
    fun `types are compared after normalizing`() {
        trie.add(listOf(entry("cmd <a:int(1,10)>", Any())))
        trie.add(listOf(entry("cmd <a:int( 1 , 10 )> more", Any())))
        assertAddRejected { trie.add(listOf(entry("cmd <a:int(1,11)> more2", Any()))) }
    }

    @Test
    fun `the same full path twice is rejected`() {
        trie.add(listOf(entry("cmd <a:int>", Any())))
        assertAddRejected { trie.add(listOf(entry("cmd <a:int>", Any()))) }
        trie.add(listOf(entry("grp", Any(), help = true)))
        assertAddRejected { trie.add(listOf(entry("grp", Any()))) }
    }

    @Test
    fun `two owners cannot both set suggestions on one node`() {
        val provider = SuggestionProvider<Src> { _, b -> b.buildFuture() }
        val a = Any()
        trie.add(listOf(entry("cmd <k:word> one", a, suggestions = mapOf("k" to provider))))
        trie.add(listOf(entry("cmd <k:word> two", a, suggestions = mapOf("k" to provider)))) // same handle
        assertAddRejected {
            trie.add(listOf(entry("cmd <k:word> three", Any(), suggestions = mapOf("k" to provider))))
        }
        trie.add(listOf(entry("cmd <k:word> four", Any()))) // no suggestions of its own: allowed
    }

    @Test
    fun `suggestions see only the arguments before the suggested one`() {
        val seen = ArrayList<String>()
        state.globals.set("seen", luaVarFunction { seen += it.arg(1).tojstring(); LuaValue.NIL })
        trie.addSuggested(
            "warp <n:int> <name:word>",
            """function(ctx) seen(tostring(ctx.args.n) .. "/" .. tostring(ctx.args.name)); return { "alpha", "beta", "a b" } end""",
        )
        assertEquals(listOf("alpha", "beta"), suggest(Src(), "warp 5 "))
        assertEquals(listOf("alpha", "beta"), suggest(Src(), "warp 5 AL")) // a function filters itself
        assertEquals("5/nil", seen.first())
    }

    @Test
    fun `static lists and Refs suggest, errors and ctx fail suggest nothing`() {
        val errors = ArrayList<Throwable>()
        trie.addSuggested("kit <name:word>", """{ "knight", "archer" }""")
        assertEquals(listOf("archer", "knight"), suggest(Src(), "kit ").sorted())

        val failing = CommandTrie<Src> { _, _ -> true }
        state.installFail("no")
        failing.addSuggested("a <name:word>", "function() fail() end", errors)
        failing.addSuggested("b <name:word>", "function() error('boom') end", errors)
        val d = dispatcher(failing)
        assertEquals(emptyList(), completions(d, "a "))
        assertTrue(errors.isEmpty(), "ctx:fail in a suggestion is not an error")
        assertEquals(emptyList(), completions(d, "b "))
        assertEquals(1, errors.size)
    }

    /** Specs parsed from `register` tables, turned into entries by the same `CommandSpec.entries` the registrar uses. */
    private fun addSpec(spec: CommandSpec, label: String) {
        trie.add(spec.entries<Src>(types(spec.paths.flatten()), { com.mojang.brigadier.Command<Src> { ran += label; 1 } }))
    }

    @Test
    fun `permissions of parsed specs through the real entry path`() {
        val arena = state.specOf("""{ "arena", permission = "px.admin", aliases = { "a" }, run = function() end }""")
        val join = state.specOf("""{ "join", permission = false, run = function() end }""", arena)
        val mod = state.specOf("""{ "kick <who:word> [<n:int>]", permission = "px.mod", run = function() end }""", arena)
        val inherited = state.specOf("""{ "reset", run = function() end }""", arena)
        listOf(arena to "arena", join to "join", mod to "kick", inherited to "reset").forEach { addSpec(it.first, it.second) }

        val nobody = Src()
        for (root in listOf("arena", "a")) {
            assertEquals(null, run(nobody, root), "parent run stays restricted: /$root")
            assertEquals(1, run(nobody, "$root join"), "open sub: /$root join")
            assertEquals(null, run(nobody, "$root kick bob"), "string sub, short variant: /$root kick")
            assertEquals(null, run(nobody, "$root kick bob 3"), "string sub, long variant: /$root kick")
            assertEquals(null, run(nobody, "$root reset"), "inherited restriction: /$root reset")
        }
        // each string only opens its own handle
        assertEquals(1, run(Src("px.mod"), "arena kick bob 3"))
        assertEquals(null, run(Src("px.mod"), "arena"))
        assertEquals(null, run(Src("px.mod"), "arena reset"))
        assertEquals(1, run(Src("px.admin"), "arena"))
        assertEquals(1, run(Src("px.admin"), "a reset"))
        assertEquals(null, run(Src("px.admin"), "arena kick bob"))
    }

    @Test
    fun `ctx typed reaches a function, whose result is not prefix filtered`() {
        val typedSeen = ArrayList<String>()
        state.globals.set("typedSeen", luaVarFunction { typedSeen += it.arg(1).tojstring(); LuaValue.NIL })
        trie.addSuggested(
            "warp <name:word>",
            """function(ctx) typedSeen(ctx.typed); return { "spawn", "my-spawn", "Spawner" } end""",
        )
        assertEquals(setOf("spawn", "my-spawn", "Spawner"), suggest(Src(), "warp awn").toSet()) // substring matches stay
        assertEquals("awn", typedSeen.last())
        suggest(Src(), "warp ")
        assertEquals("", typedSeen.last())
    }

    @Test
    fun `lists and Refs are filtered by case insensitive prefix`() {
        state.installRef()
        val one = CommandTrie<Src> { _, _ -> true }
        one.addSuggested("a <name:word>", """{ "Knight", "knave", "archer" }""")
        one.addSuggested("b <name:word>", """ref.new({ "Knight", "knave", "archer" })""")
        val d = dispatcher(one)
        for (cmd in listOf("a", "b")) {
            val got = completions(d, "$cmd KN")
            assertEquals(setOf("Knight", "knave"), got.toSet())
        }
    }

    @Test
    fun `at most 100 entries are sent, after the space check`() {
        trie.addSuggested(
            "warp <name:word>",
            """function() local t = { "has space" } for i = 1, 150 do t[#t + 1] = "w" .. i end return t end""",
        )
        val got = suggest(Src(), "warp ")
        assertEquals(100, got.size)
        assertTrue("has space" !in got)
        assertEquals("w1", got.first())
    }
}
