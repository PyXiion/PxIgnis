package ru.pyxiion.ignis

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.exceptions.CommandSyntaxException
import ru.pyxiion.ignis.commands.CommandCooldowns
import ru.pyxiion.ignis.commands.CommandTrie
import ru.pyxiion.ignis.commands.MAX_VARIANTS
import ru.pyxiion.ignis.commands.SyntaxNode
import ru.pyxiion.ignis.commands.generateCommandPaths
import ru.pyxiion.ignis.commands.parseChoiceOptions
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class CmdSrc(vararg val perms: String)

/**
 * Variant generation, `CommandSpec` names/types, trie visibility and `CommandCooldowns`, beyond what
 * `CommandTrieTest`, `SyntaxParserTest`, `BuildVariantsTest`, `CommandSpecTest` and `CooldownsTest` already pin.
 */
class InvariantCommandTrieTest {
    private val state: LuaState = JsePlatform.standardState()

    private fun types(nodes: List<SyntaxNode>): Map<String, ArgumentType<*>> =
        nodes.filterIsInstance<SyntaxNode.Argument>().associate {
            it.name to (if (it.typeDef.startsWith("int")) IntegerArgumentType.integer() else StringArgumentType.word())
        }

    private fun entry(
        nodes: List<SyntaxNode>,
        owner: Any,
        permission: String? = null,
        grantsVisibility: Boolean = true,
        checksPermission: Boolean = true,
    ): CommandTrie.Entry<CmdSrc> = CommandTrie.Entry(
        nodes = nodes,
        owner = owner,
        argTypes = types(nodes),
        permission = permission,
        executor = { 1 },
        grantsVisibility = grantsVisibility,
        checksPermission = checksPermission,
    )

    private fun literal(name: String) = listOf<SyntaxNode>(SyntaxNode.Literal(name))

    private fun dispatcher(trie: CommandTrie<CmdSrc>): CommandDispatcher<CmdSrc> = CommandDispatcher<CmdSrc>().also { d ->
        trie.build().values.forEach { d.root.addChild(it) }
    }

    /** The command's result, or null when the sender cannot reach it. */
    private fun runCommand(trie: CommandTrie<CmdSrc>, source: CmdSrc, input: String): Int? = try {
        dispatcher(trie).execute(input, source)
    } catch (_: CommandSyntaxException) {
        null
    }

    @Test
    fun `optional arguments can only be dropped from the right`() {
        val variants = generateCommandPaths("cmd [<a:int>] [<b:int>]")
        assertEquals(3, variants.size, "two optional arguments must give exactly three prefixes")
        assertEquals(listOf(SyntaxNode.Literal("cmd")), variants[0])
        assertEquals(
            listOf(SyntaxNode.Literal("cmd"), SyntaxNode.Argument("a", "int", true)),
            variants[1],
        )
        assertEquals(
            listOf(SyntaxNode.Literal("cmd"), SyntaxNode.Argument("a", "int", true), SyntaxNode.Argument("b", "int", true)),
            variants[2],
        )
        assertFalse(
            variants.any { variant ->
                variant.none { it is SyntaxNode.Argument && it.name == "a" } &&
                    variant.any { it is SyntaxNode.Argument && it.name == "b" }
            },
            "a middle optional was dropped while a later one was kept: $variants",
        )
    }

    @Test
    fun `the variant accounting bounds the real expansion`() {
        // (optional arguments + 1) * alternatives of every choice = 3 * 2 * 2 = 12
        val tight = generateCommandPaths("cmd <c:choice=x,y> <d:choice=one,two> [<a:int>] [<b:int>]")
        assertEquals(12, tight.size, "the produced expansion does not reach the count")
        assertEquals(12, tight.toSet().size, "the same path was produced twice")

        // the same count of 12, but the alternatives of a choice behind another optional are not all reachable:
        // 1 + 2 + 4 = 7 paths, because a variant cannot keep `d` while dropping `c`
        val optional = generateCommandPaths("cmd [<c:choice=x,y>] [<d:choice=one,two>]")
        assertEquals(7, optional.size)
        // The old formula charged both choices into every prefix: 3 * 2 * 2 = 12, four paths that do not exist.
        assertTrue(optional.size != (2 + 1) * 2 * 2, "the expansion matches the old over-count of 12")

        // exactly at the cap: 1 * 2^7 == MAX_VARIANTS
        val atLimit = (1..7).joinToString(" ") { "<c$it:choice=on,off>" }
        assertEquals(MAX_VARIANTS, generateCommandPaths("cmd $atLimit").size)

        val pastLimit = (1..8).joinToString(" ") { "<c$it:choice=on,off>" }
        val error = assertFailsWith<IllegalArgumentException>(pastLimit) { generateCommandPaths("cmd $pastLimit") }
        assertTrue(error.message!!.contains("more than $MAX_VARIANTS"), error.message!!)
    }

    @Test
    fun `a syntax whose real expansion fits in the cap is not rejected`() {
        val optional = (1..5).joinToString(" ") { "[<c$it:choice=on,off>]" }
        // A choice behind an optional only multiplies in the prefixes that keep it: 1 + 2 + 4 + 8 + 16 + 32 = 63.
        val paths = generateCommandPaths("cmd $optional")
        assertEquals(63, paths.size, "a syntax whose real expansion is 63 <= $MAX_VARIANTS was rejected")
    }

    @Test
    fun `a huge expansion is rejected without the count overflowing past the cap`() {
        // 2^64 choices alone overflow a Long to 0, and saturating only at the final sum would let the syntax through
        // and then allocate 2^64 paths. Every step must stop at the cap.
        val many = (1..64).joinToString(" ") { "<c$it:choice=on,off>" }
        val error = assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd $many") }
        assertTrue(error.message!!.contains("more than $MAX_VARIANTS"), error.message!!)

        // The same overflow reached through optionals: the shortest prefix already exceeds the cap.
        val optional = (1..64).joinToString(" ") { "[<c$it:choice=on,off>]" }
        assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd $optional") }

        // A choice with a large option list overflows only when multiplied, not by its own size.
        val wide = "choice=" + (1..200).joinToString(",") { "v$it" }
        assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd <m:$wide> <n:$wide> <p:$wide>") }
    }

    @Test
    fun `a choice takes one bare option and rejects malformed ones`() {
        assertEquals(listOf("solo"), parseChoiceOptions("choice=solo"))
        assertEquals(
            listOf(SyntaxNode.Choice("m", "solo")),
            generateCommandPaths("cmd <m:choice=solo>").single().drop(1),
        )
        assertEquals(listOf("a", "b"), parseChoiceOptions("choice=a, b"))

        for (bad in listOf(
            "choice=", // blank payload
            "choice= ", // blank payload after trimming
            "choice=a,,b", // empty option
            "choice=,a",
            "choice=a b,c", // space
            "choice=x<y,z", // <
            "choice=a:b,c", // :
            "choice=a,a", // duplicate
            "choice=a, a", // duplicate after trimming
        )) {
            assertFailsWith<IllegalArgumentException>(bad) { parseChoiceOptions(bad) }
        }
        assertFailsWith<IllegalArgumentException>("choice= inside a syntax") { generateCommandPaths("cmd <m:choice= >") }
    }

    @Test
    fun `rootNames puts the literal first and paths alias only the root node`() {
        val warp = state.specOf("""{ "warp <n:int> [<who:word>]", aliases = { "w" } }""")
        assertEquals(listOf("warp", "w"), warp.rootNames)
        assertEquals(4, warp.paths.size, "two variants, each under the literal and the alias")
        assertEquals(listOf(SyntaxNode.Literal("warp"), SyntaxNode.Argument("n", "int", false)), warp.paths[0])
        assertEquals(listOf(SyntaxNode.Literal("w"), SyntaxNode.Argument("n", "int", false)), warp.paths[1])
        assertEquals(
            listOf(SyntaxNode.Literal("w"), SyntaxNode.Argument("n", "int", false), SyntaxNode.Argument("who", "word", true)),
            warp.paths[3],
        )

        val arena = state.specOf("""{ "arena", aliases = { "a" } }""")
        val kick = state.specOf("""{ "kick <who:word>" }""", arena)
        assertEquals(listOf("arena", "a"), kick.rootNames)
        assertEquals(2, kick.paths.size)
        assertEquals(
            listOf(SyntaxNode.Literal("a"), SyntaxNode.Literal("kick"), SyntaxNode.Argument("who", "word", false)),
            kick.paths[1],
            "an alias of a nested command must keep the subcommand's own literals",
        )
    }

    @Test
    fun `argTypes holds only plain arguments, so no choice type ever reaches the registrar`() {
        val plain = state.specOf("""{ "warp <n:int> [<who:word>]" }""")
        assertEquals(mapOf("n" to "int", "who" to "word"), plain.argTypes)

        // FINDING against the ticket's premise: a choice argument is expanded to Choice nodes before
        // `arguments(variants)` runs, so `argTypes` has no `m` entry at all instead of `m -> "choice=on,off"`.
        // That keeps the `choice=` type def out of CommandRegistrar's ArgumentTypes.resolveType, which would reject
        // it; the `suggest` rejection comes from the Choice nodes, not from argTypes.
        val choice = state.specOf("""{ "mode <m:choice=on,off> <n:int>" }""")
        assertEquals(mapOf("n" to "int"), choice.argTypes)
        assertNull(choice.argTypes["m"])

        val rejection = assertFailsWith<IllegalArgumentException> {
            state.specOf("""{ "mode <m:choice=on,off>", suggest = { m = { "on" } } }""")
        }
        assertTrue(rejection.message!!.contains("fixed completions"), rejection.message!!)
    }

    @Test
    fun `generated help adds no visibility while a sub command's permission opens its ancestors`() {
        val trie = CommandTrie<CmdSrc> { source, permission -> permission in source.perms }
        trie.add(listOf(entry(literal("arena"), Any(), "px.admin", grantsVisibility = false, checksPermission = false)))
        trie.add(listOf(entry(literal("arena") + SyntaxNode.Literal("join"), Any(), "px.join")))
        trie.add(listOf(entry(literal("arena") + SyntaxNode.Literal("stats"), Any(), "px.stats")))

        val arena = dispatcher(trie).root.getChild("arena")
        assertFalse(arena.canUse(CmdSrc()), "the generated help kept its node visible to everyone")
        assertFalse(
            arena.canUse(CmdSrc("px.admin")),
            "grantsVisibility=false still added its own permission to the node's visibility",
        )
        assertTrue(arena.canUse(CmdSrc("px.join")), "a sub command's permission must open its ancestors")
        assertTrue(arena.canUse(CmdSrc("px.stats")), "every permission of a path through the node counts")
        assertFalse(arena.getChild("join").canUse(CmdSrc("px.stats")), "a sibling's permission opened this sub command")

        // the help runs for a sender its visibility admits (checksPermission=false stays unchecked), and the
        // restricted sub command still checks its own permission
        assertEquals(1, runCommand(trie, CmdSrc("px.join"), "arena"))
        assertNull(runCommand(trie, CmdSrc("px.join"), "arena stats"))
    }

    @Test
    fun `a blocked call and a rejected parse leave the running cooldown alone`() {
        var now = 1_000L
        val cooldowns = CommandCooldowns { now }
        val handle = Any()
        val player = UUID.randomUUID()

        assertTrue(cooldowns.enter(handle, player, false, 5.0) { "first" } is CommandCooldowns.Entry.Go<*>)
        // with the clock advanced, a blocked call must still report the remaining time of the ORIGINAL charge
        now = 4_000L
        val blocked = cooldowns.enter(handle, player, false, 5.0) { "second" } as CommandCooldowns.Entry.Blocked
        assertEquals(2_000L, blocked.remainingMillis, "a blocked call restarted the cooldown")

        // the arguments are parsed before the gate is consulted, so a parse error must not charge or restart either
        now = 5_000L
        assertFailsWith<IllegalStateException> {
            cooldowns.enter(handle, player, false, 5.0) { error("bad selector") }
        }
        val afterParseError = cooldowns.enter(handle, player, false, 5.0) { "third" } as CommandCooldowns.Entry.Blocked
        assertEquals(1_000L, afterParseError.remainingMillis, "a failed parse charged or restarted the cooldown")

        // refund clears the charge, so the next call runs at once
        now = 6_000L
        (cooldowns.enter(handle, player, false, 5.0) { "fourth" } as CommandCooldowns.Entry.Go<*>).refund()
        assertTrue(cooldowns.enter(handle, player, false, 5.0) { "fifth" } is CommandCooldowns.Entry.Go<*>)
    }

    @Test
    fun `zero and negative seconds never block and never touch a running cooldown`() {
        var now = 1_000L
        val cooldowns = CommandCooldowns { now }
        val handle = Any()
        val player = UUID.randomUUID()

        assertEquals(0L, cooldowns.acquire(handle, player, 5.0))
        now = 2_000L
        assertEquals(4_000L, cooldowns.acquire(handle, player, 5.0))
        // a zero or negative call must neither block nor overwrite the running charge: the remaining time of the
        // still original charge is what the next positive call reports
        assertEquals(0L, cooldowns.acquire(handle, player, 0.0))
        assertEquals(0L, cooldowns.acquire(handle, player, -5.0))
        assertEquals(4_000L, cooldowns.acquire(handle, player, 5.0), "a zero or negative call restarted the cooldown")

        // a handle that never had a positive charge gets none from them, however many are made
        val fresh = Any()
        repeat(3) {
            assertEquals(0L, cooldowns.acquire(fresh, player, 0.0))
            assertEquals(0L, cooldowns.acquire(fresh, player, -5.0))
            assertTrue(cooldowns.enter(fresh, player, false, 0.0) { "free" } is CommandCooldowns.Entry.Go<*>)
        }
        now = 3_000L
        assertEquals(0L, cooldowns.acquire(fresh, player, 5.0), "a zero or negative call recorded a charge")
        assertEquals(5_000L, cooldowns.acquire(fresh, player, 5.0), "the fresh charge did not start")
    }
}
