package ru.pyxiion.ignis

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import ru.pyxiion.ignis.commands.CommandSpec
import ru.pyxiion.ignis.commands.CommandTrie
import ru.pyxiion.ignis.commands.SyntaxNode
import ru.pyxiion.ignis.commands.generateCommandPaths
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class GroupSrc(vararg val perms: String)

/**
 * The contract between [CommandSpec] and [CommandTrie] that the generated help relies on: a group handle registers
 * no entry of its own, so the entry built for its help is the only thing that creates its argument nodes — and the
 * trie creates every argument node of an entry, demanding the type for each.
 */
class InvariantRegistrarTest {
    private val state = JsePlatform.standardState()

    private fun spec(constructor: String, parent: CommandSpec? = null): CommandSpec =
        CommandSpec.parse(state.tableOf(constructor), parent)

    private fun dispatcher(trie: CommandTrie<GroupSrc>): CommandDispatcher<GroupSrc> =
        CommandDispatcher<GroupSrc>().also { d -> trie.build().values.forEach { d.root.addChild(it) } }

    /** What `CommandRegistrar.finish` builds: a types map covering every argument of the handle. */
    private fun typesOf(spec: CommandSpec): Map<String, ArgumentType<*>> =
        spec.argTypes.mapValues {
            if (it.value.startsWith("int")) IntegerArgumentType.integer() else StringArgumentType.word()
        }

    private fun helpEntry(
        spec: CommandSpec,
        path: List<SyntaxNode>,
        result: Int,
    ): CommandTrie.Entry<GroupSrc> = CommandTrie.Entry(
        nodes = path,
        owner = spec,
        argTypes = typesOf(spec),
        permission = null,
        executor = Command { _: CommandContext<GroupSrc> -> result },
        grantsVisibility = false,
        checksPermission = false,
    )

    @Test
    fun `a group declares the types of its own arguments`() {
        // The registrar derives the help entry's types from exactly this map; an empty one is what made the trie
        // throw NoSuchElementException instead of registering the group's help.
        val arena = spec("{ \"arena <id:int>\" }")
        arena.children.add(spec("{ \"team\" }", arena))
        assertEquals(mapOf("id" to "int"), arena.argTypes)
        assertTrue(arena.run == null, "the handle must be a group for the help path to be the only entry")
    }

    @Test
    fun `a help entry whose types cover the handle registers without another registration`() {
        // No sibling registration creates `id`: the help entry itself must, which is why it needs the types. The
        // node is deliberately invisible (`grantsVisibility = false`); registering it must still build the tree.
        val arena = spec("{ \"arena <id:int>\" }")
        val trie = CommandTrie<GroupSrc> { _: GroupSrc, _: String -> true }
        trie.add(listOf(helpEntry(arena, arena.variants.single(), 7)))
        val root = trie.build().getValue("arena")
        assertEquals("id", root.children.single().name)
    }

    @Test
    fun `a help entry without the argument types is rejected as a bug, not silently mistyped`() {
        // The trie's own guard: it must never invent a node without a type, so a missing entry fails loudly rather
        // than registering an argument whose Brigadier type is wrong for real commands.
        val arena = spec("{ \"arena <id:int>\" }")
        val trie = CommandTrie<GroupSrc> { _: GroupSrc, _: String -> true }
        val entry = CommandTrie.Entry(
            nodes = arena.variants.single(),
            owner = arena,
            argTypes = emptyMap<String, ArgumentType<*>>(),
            permission = null,
            executor = Command { _: CommandContext<GroupSrc> -> 1 },
            grantsVisibility = false,
            checksPermission = false,
        )
        val failure = assertFailsWith<NoSuchElementException> { trie.add(listOf(entry)) }
        assertNotNull(failure.message)
    }

    @Test
    fun `a literal and an argument still cannot share a name`() {
        val trie = CommandTrie<GroupSrc> { _: GroupSrc, _: String -> true }
        trie.add(listOf(CommandTrie.Entry(generateCommandPaths("cmd x").single(), Any(), emptyMap(), null, Command { 1 })))
        assertFailsWith<IllegalArgumentException> {
            trie.add(
                listOf(
                    CommandTrie.Entry(
                        generateCommandPaths("cmd <x:word>").single(),
                        Any(),
                        mapOf("x" to StringArgumentType.word()),
                        null,
                        Command { 2 },
                    ),
                ),
            )
        }
    }
}
