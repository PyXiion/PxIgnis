package ru.pyxiion.ignis.commands

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.suggestion.SuggestionProvider
import ru.pyxiion.luanova.vm2.LuaFunction
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue

/**
 * One `register { ... }` / `handle:sub { ... }` table, validated. [syntax] is the full syntax including the
 * parent's. A permission of null means everyone. Pure data: no Minecraft types.
 */
class CommandSpec(
    val syntax: String,
    val variants: List<List<SyntaxNode>>,
    val run: LuaFunction?,
    val permission: String?,
    val aliases: List<String>,
    val cooldown: Double,
    val anySource: Boolean,
    val suggest: Map<String, LuaValue>,
    val description: String?,
    /** The top-level handle (this one for a top-level command). */
    private val parent: CommandSpec?,
) {
    val root: CommandSpec get() = parent?.root ?: this

    /** The root literal and the aliases. */
    val rootNames: List<String> get() = listOf((variants[0][0] as SyntaxNode.Literal).value) + aliases

    /** Every variant of this handle, and each of them under every alias. */
    val paths: List<List<SyntaxNode>>
        get() = variants.flatMap { variant ->
            listOf(variant) + aliases.map { alias -> listOf<SyntaxNode>(SyntaxNode.Literal(alias)) + variant.drop(1) }
        }

    /**
     * The tree entries of this handle: one per path, all with its resolved permission and the given [executor].
     * [grantsVisibility] and [checksPermission] are passed on to every entry.
     */
    fun <S> entries(
        argTypes: Map<String, ArgumentType<*>>,
        executor: (path: List<SyntaxNode>) -> Command<S>,
        suggestions: (path: List<SyntaxNode>) -> Map<String, SuggestionProvider<S>> = { emptyMap() },
        grantsVisibility: Boolean = true,
        checksPermission: Boolean = true,
    ): List<CommandTrie.Entry<S>> = paths.map { path ->
        CommandTrie.Entry(
            path, this, argTypes, permission, executor(path), suggestions(path),
            grantsVisibility = grantsVisibility, checksPermission = checksPermission,
        )
    }

    /** Subcommands registered under this handle, in registration order. */
    val children = ArrayList<CommandSpec>()

    /** Argument names with their type definitions. */
    val argTypes: Map<String, String> = arguments(variants).associate { it.name to it.typeDef }

    companion object {
        /** The handles that have neither `run` nor subcommands; they cannot be registered. */
        fun emptyGroups(groups: List<CommandSpec>): List<String> =
            groups.filter { it.children.isEmpty() }.map { "command /${it.syntax}: a handle without run needs subcommands" }

        private val FIELDS = setOf("run", "description", "permission", "aliases", "cooldown", "anySource", "suggest")

        /** Throws [IllegalArgumentException] describing the first problem; nothing is registered by parsing. */
        fun parse(table: LuaTable, parent: CommandSpec?): CommandSpec {
            checkKeys(table)
            val own = table.get(1)
            require(own.type() == LuaValue.TSTRING) { "the first element must be the syntax string" }
            val ownSyntax = own.tojstring()
            if (parent != null) {
                requireLiteralFirst(SyntaxParser(ownSyntax).parse()) {
                    "a subcommand syntax must start with a literal: '$ownSyntax'"
                }
            }
            if (parent != null) {
                require(SyntaxParser(parent.syntax).parse().none { it is SyntaxNode.Argument && it.isOptional }) {
                    "a subcommand cannot be added under '${parent.syntax}': its syntax has optional arguments"
                }
            }
            val syntax = if (parent == null) ownSyntax else "${parent.syntax} $ownSyntax"
            val variants = generateCommandPaths(syntax)

            val run = table.get("run").let {
                require(it.isnil() || it is LuaFunction) { "run must be a function, got ${it.typename()}" }
                it as? LuaFunction
            }

            val aliases = if (parent != null) {
                require(table.get("aliases").isnil()) { "aliases are only allowed on a top-level command" }
                parent.aliases
            } else parseAliases(table.get("aliases"), (variants[0][0] as SyntaxNode.Literal).value)

            val permission = when (val p = table.get("permission")) {
                LuaValue.NIL -> parent?.permission
                LuaValue.FALSE -> null
                else -> {
                    require(p.type() == LuaValue.TSTRING && p.tojstring().isNotBlank()) {
                        "permission must be false or a non-empty string, got ${p.typename()}"
                    }
                    p.tojstring()
                }
            }

            val cooldown = when (val c = table.get("cooldown")) {
                LuaValue.NIL -> parent?.cooldown ?: 0.0
                else -> {
                    require(c.type() == LuaValue.TNUMBER && c.todouble().isFinite() && c.todouble() >= 0) {
                        "cooldown must be a number of seconds >= 0"
                    }
                    c.todouble()
                }
            }

            val anySource = when (val c = table.get("anySource")) {
                LuaValue.NIL -> parent?.anySource ?: false
                else -> {
                    require(c.type() == LuaValue.TBOOLEAN) { "anySource must be a boolean" }
                    c.toboolean()
                }
            }

            val description = table.get("description").let {
                if (it.isnil()) null else {
                    require(it.type() == LuaValue.TSTRING && '\n' !in it.tojstring()) {
                        "description must be a one-line string"
                    }
                    it.tojstring()
                }
            }

            val suggest = parseSuggest(table.get("suggest"), variants)
            return CommandSpec(syntax, variants, run, permission, aliases, cooldown, anySource, suggest, description, parent)
        }

        private fun checkKeys(table: LuaTable) {
            var key: LuaValue = LuaValue.NIL
            while (true) {
                val next = table.next(key)
                key = next.arg1()
                if (key.isnil()) return
                if (key.type() == LuaValue.TSTRING) {
                    require(key.tojstring() in FIELDS) { "unknown field '${key.tojstring()}'" }
                } else {
                    require(key.isint() && key.toint() == 1) { "unexpected table element [${key.tojstring()}]" }
                }
            }
        }

        private fun parseAliases(value: LuaValue, name: String): List<String> {
            if (value.isnil()) return emptyList()
            require(value is LuaTable) { "aliases must be a list of strings" }
            val out = ArrayList<String>()
            for (i in 1..value.length()) {
                val alias = value.get(i)
                require(alias.type() == LuaValue.TSTRING) { "aliases must be a list of strings" }
                val text = alias.tojstring()
                require(text.isNotEmpty() && text.none { it.isWhitespace() || it in "<[" }) {
                    "alias '$text' must be a single word"
                }
                require(text != name && text !in out) { "duplicate alias '$text'" }
                out.add(text)
            }
            return out
        }

        private fun parseSuggest(value: LuaValue, variants: List<List<SyntaxNode>>): Map<String, LuaValue> {
            if (value.isnil()) return emptyMap()
            require(value is LuaTable) { "suggest must be a table { argName = source }" }
            val args = arguments(variants).associateBy { it.name }
            val choices = variants.flatten().filterIsInstance<SyntaxNode.Choice>().map { it.argName }.toSet()
            val out = LinkedHashMap<String, LuaValue>()
            var key: LuaValue = LuaValue.NIL
            while (true) {
                val next = value.next(key)
                key = next.arg1()
                if (key.isnil()) break
                require(key.type() == LuaValue.TSTRING) { "suggest keys must be argument names" }
                val name = key.tojstring()
                require(name !in choices) { "suggest.$name: a choice argument has fixed completions" }
                val arg = args[name] ?: throw IllegalArgumentException("suggest.$name: no suggestible argument '$name' in the syntax")
                val source = next.arg(2)
                LuaSuggestions.validate(name, source)
                out[name] = source
            }
            return out
        }
    }
}
