package ru.pyxiion.ignis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import ru.pyxiion.ignis.commands.SyntaxNode
import ru.pyxiion.ignis.commands.SyntaxParser
import ru.pyxiion.ignis.commands.TypeSpec
import ru.pyxiion.ignis.commands.parseTypeSpec
import ru.pyxiion.ignis.commands.generateCommandPaths

class SyntaxParserTest {

    @Test
    fun `parses single literal`() {
        val nodes = SyntaxParser("gamemode").parse()
        assertEquals(listOf(SyntaxNode.Literal("gamemode")), nodes)
    }

    @Test
    fun `parses multiple literals`() {
        val nodes = SyntaxParser("cmd sub").parse()
        assertEquals(listOf(SyntaxNode.Literal("cmd"), SyntaxNode.Literal("sub")), nodes)
    }

    @Test
    fun `parses literal with required arg`() {
        val nodes = SyntaxParser("cmd <name:text>").parse()
        assertEquals(
            listOf(SyntaxNode.Literal("cmd"), SyntaxNode.Argument("name", "text", false)),
            nodes
        )
    }

    @Test
    fun `parses literal with multiple required args`() {
        val nodes = SyntaxParser("cmd <name:text> <count:int>").parse()
        assertEquals(3, nodes.size)
        assertEquals(SyntaxNode.Literal("cmd"), nodes[0])
        assertEquals(SyntaxNode.Argument("name", "text", false), nodes[1])
        assertEquals(SyntaxNode.Argument("count", "int", false), nodes[2])
    }

    @Test
    fun `parses optional arg`() {
        val nodes = SyntaxParser("cmd [opt:bool]").parse()
        assertEquals(
            listOf(SyntaxNode.Literal("cmd"), SyntaxNode.Argument("opt", "bool", true)),
            nodes
        )
    }

    @Test
    fun `parses optional arg with legacy angle bracket wrapper`() {
        val nodes = SyntaxParser("cmd [<name:text>]").parse()
        assertEquals(
            listOf(SyntaxNode.Literal("cmd"), SyntaxNode.Argument("name", "text", true)),
            nodes
        )
    }

    @Test
    fun `parses choice arg`() {
        val nodes = SyntaxParser("cmd <mode:choice=creative,survival>").parse()
        assertEquals(2, nodes.size)
        assertEquals(SyntaxNode.Literal("cmd"), nodes[0])
        assertEquals(SyntaxNode.Argument("mode", "choice=creative,survival", false), nodes[1])
    }

    @Test
    fun `parses required and optional together`() {
        val nodes = SyntaxParser("gamemode <mode:choice=creative,spectator> [target:player]").parse()
        assertEquals(3, nodes.size)
        assertEquals(SyntaxNode.Literal("gamemode"), nodes[0])
        assertEquals(SyntaxNode.Argument("mode", "choice=creative,spectator", false), nodes[1])
        assertEquals(SyntaxNode.Argument("target", "player", true), nodes[2])
    }

    @Test
    fun `handles extra whitespace`() {
        val nodes = SyntaxParser("  cmd   <arg:text>  ").parse()
        assertEquals(
            listOf(SyntaxNode.Literal("cmd"), SyntaxNode.Argument("arg", "text", false)),
            nodes
        )
    }

    @Test
    fun `errors on missing type`() {
        assertFailsWith<IllegalArgumentException> {
            SyntaxParser("cmd <name>").parse()
        }
    }

    @Test
    fun `errors on empty name`() {
        assertFailsWith<IllegalArgumentException> {
            SyntaxParser("cmd <:text>").parse()
        }
    }

    @Test
    fun `errors on empty type`() {
        assertFailsWith<IllegalArgumentException> {
            SyntaxParser("cmd <name:>").parse()
        }
    }

    @Test
    fun `errors on missing closing bracket`() {
        assertFailsWith<IllegalArgumentException> {
            SyntaxParser("cmd <name:text").parse()
        }
    }

    @Test
    fun `empty input returns empty list`() {
        val nodes = SyntaxParser("").parse()
        assertTrue(nodes.isEmpty())
    }

    @Test
    fun `whitespace only returns empty list`() {
        val nodes = SyntaxParser("   ").parse()
        assertTrue(nodes.isEmpty())
    }

    @Test
    fun `errors on required after optional`() {
        val ex = assertFailsWith<IllegalArgumentException> {
            generateCommandPaths("cmd [opt:bool] <req:text>")
        }
        assertTrue(ex.message!!.contains("req"))
    }

    @Test
    fun `no error when optional follows required`() {
        val nodes = SyntaxParser("cmd <req:text> [opt:bool]").parse()
        assertEquals(3, nodes.size)
        assertEquals(SyntaxNode.Argument("req", "text", false), nodes[1])
        assertEquals(SyntaxNode.Argument("opt", "bool", true), nodes[2])
    }

    @Test
    fun `literal after required arg`() {
        val nodes = SyntaxParser("cmd <target:player> do").parse()
        assertEquals(
            listOf(
                SyntaxNode.Literal("cmd"),
                SyntaxNode.Argument("target", "player", false),
                SyntaxNode.Literal("do")
            ),
            nodes
        )
    }

    @Test
    fun `subcommands with same argument before literal`() {
        val doNodes = SyntaxParser("cmd <target:player> do").parse()
        val undoNodes = SyntaxParser("cmd <target:player> undo").parse()
        assertEquals(
            listOf(
                SyntaxNode.Literal("cmd"),
                SyntaxNode.Argument("target", "player", false),
                SyntaxNode.Literal("do")
            ),
            doNodes
        )
        assertEquals(
            listOf(
                SyntaxNode.Literal("cmd"),
                SyntaxNode.Argument("target", "player", false),
                SyntaxNode.Literal("undo")
            ),
            undoNodes
        )
    }

    @Test
    fun `parses ranges`() {
        assertEquals(TypeSpec("int", 1.0, 10.0), parseTypeSpec("int(1,10)"))
        assertEquals(TypeSpec("int", -5.0, 5.0), parseTypeSpec("int( -5 , 5 )"))
        assertEquals(TypeSpec("double", 0.5, 2.25), parseTypeSpec("double(0.5,2.25)"))
        
        assertEquals(TypeSpec("int"), parseTypeSpec("int"))
    }

    @Test
    fun `rejects bad ranges`() {
        for (bad in listOf("int(5,1)", "int(1)", "int(1,2,3)", "int(a,b)", "int(1.5,3)", "int(,3)", "word(1,2)", "double(1,inf)")) {
            assertFailsWith<IllegalArgumentException>(bad) { parseTypeSpec(bad) }
        }
    }

    @Test
    fun `range argument in a syntax string`() {
        val nodes = generateCommandPaths("cmd <n:int(1,5)>").single()
        assertEquals(SyntaxNode.Argument("n", "int(1,5)", false), nodes[1])
    }

    @Test
    fun `new argument types are known`() {
        for (type in listOf("players", "entities", "item", "block", "vec3", "time", "dimension", "gamemode", "uuid")) {
            assertEquals(TypeSpec(type), parseTypeSpec(type))
        }
    }

    @Test
    fun `unknown type is rejected`() {
        val ex = assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd <a:nope>") }
        assertTrue(ex.message!!.contains("nope"))
    }

    @Test
    fun `nothing may follow a text argument`() {
        assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd <a:text> tail") }
        assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd <a:text> <b:int>") }
        assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd <a:text> [<b:text>]") }
        assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd [a:text] tail") }
        generateCommandPaths("cmd sub <a:int> <b:text>")
    }

    @Test
    fun `first token must be a literal`() {
        assertFailsWith<IllegalArgumentException> { generateCommandPaths("<a:int> cmd") }
    }

    @Test
    fun `duplicate argument names are rejected`() {
        assertFailsWith<IllegalArgumentException> { generateCommandPaths("cmd <a:int> <a:word>") }
    }
}

