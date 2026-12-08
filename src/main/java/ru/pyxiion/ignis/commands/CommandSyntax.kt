package ru.pyxiion.ignis.commands

import ru.pyxiion.ignis.types.LuaArgumentType

/** A parsed `<name:type>` type: its name and, for `int`/`double`, the inclusive range of `int(min,max)`. */
data class TypeSpec(val name: String, val min: Double? = null, val max: Double? = null)

/** Built-in types without a range. Together with [RANGED_TYPES], these are the names [ArgumentTypes] provides. */
internal val SIMPLE_TYPES = setOf(
    "text", "word", "player", "entity", "players", "entities", "bool", "block_pos",
    "item", "block", "vec3", "time", "dimension", "gamemode", "uuid",
)
/** Built-in types that take an optional `(min,max)` range. */
internal val RANGED_TYPES = setOf("int", "double")
private val RANGE_FORM = Regex("""^(\w+)\((.*)\)$""")

/** Parses a non-`choice` type definition; unknown names and malformed ranges throw [IllegalArgumentException]. */
fun parseTypeSpec(typeDef: String): TypeSpec {
    val trimmed = typeDef.trim()
    val range = RANGE_FORM.matchEntire(trimmed)
    if (range == null) {
        require(trimmed in SIMPLE_TYPES || trimmed in RANGED_TYPES) { "Unknown argument type '$trimmed'" }
        return TypeSpec(trimmed)
    }
    val name = range.groupValues[1]
    require(name in RANGED_TYPES) { "Type '$name' does not take a range; only int and double do" }
    val bounds = range.groupValues[2].split(",").map { it.trim() }
    require(bounds.size == 2 && bounds.all { it.isNotEmpty() }) { "Range '$trimmed' must be $name(min,max)" }
    val (min, max) = bounds.map { text ->
        val value = if (name == "int") text.toIntOrNull()?.toDouble() else text.toDoubleOrNull()?.takeIf { it.isFinite() }
        value ?: throw IllegalArgumentException("Range bound '$text' of '$trimmed' is not a valid $name")
    }
    require(min <= max) { "Range '$trimmed' has min greater than max" }
    return TypeSpec(name, min, max)
}

sealed interface SyntaxNode {
    data class Literal(val value: String) : SyntaxNode
    data class Argument(val name: String, val typeDef: String, val isOptional: Boolean) : SyntaxNode {
        /** A `choice=a,b` argument, which [generateCommandPaths] turns into [Choice] nodes. */
        val isChoice: Boolean get() = typeDef.startsWith(CHOICE_PREFIX)
    }

    /**
     * One alternative of a `<name:choice=a,b,c>` argument. It is a plain Brigadier literal, so parsing, errors and
     * suggestions are vanilla; the handler receives [value] as the argument.
     */
    data class Choice(val argName: String, val value: String) : SyntaxNode
}

/** The arguments of every variant, in order. */
internal fun arguments(variants: List<List<SyntaxNode>>): List<SyntaxNode.Argument> =
    variants.flatten().filterIsInstance<SyntaxNode.Argument>()

data class ArgDef(
    val luaType: LuaArgumentType,
    val isOptional: Boolean
)

class SyntaxParser(private val syntax: String) {
    private var pos = 0

    fun parse(): List<SyntaxNode> {
        val nodes = mutableListOf<SyntaxNode>()
        skipWhitespace()
        while (pos < syntax.length) {
            nodes.add(
                when (syntax[pos]) {
                    '<' -> parseRequiredArg()
                    '[' -> parseOptionalArg()
                    else -> parseLiteral()
                }
            )
            skipWhitespace()
        }
        return nodes
    }

    private fun parseLiteral(): SyntaxNode.Literal {
        val start = pos
        while (pos < syntax.length && syntax[pos] != ' ' && syntax[pos] !in "<[") pos++
        if (pos == start) error("Expected literal, argument, or end at position $pos")
        val literal = syntax.substring(start, pos)
        require(literal.none { it in ">]:" || it.isWhitespace() }) {
            "Literal '$literal' must not contain whitespace other than a space, or any of > ] :"
        }
        return SyntaxNode.Literal(literal)
    }

    private fun parseRequiredArg(): SyntaxNode.Argument {
        return parseBracketedContent('<', '>', isOptional = false)
    }

    private fun parseOptionalArg(): SyntaxNode.Argument {
        return parseBracketedContent('[', ']', isOptional = true)
    }

    private fun parseBracketedContent(open: Char, close: Char, isOptional: Boolean): SyntaxNode.Argument {
        val argStart = pos
        require(syntax[pos] == open) { "Expected '$open' at position $pos" }
        pos++

        val nameStart = pos
        var colonPos = -1

        while (pos < syntax.length && syntax[pos] != close) {
            if (syntax[pos] == ':' && colonPos == -1) colonPos = pos
            pos++
        }

        require(pos < syntax.length) { "Missing closing '$close' for argument starting at position $argStart" }
        require(colonPos != -1) {
            "Argument '${syntax.substring(nameStart, pos)}' is missing type specification. Use <name:type>."
        }

        var name = syntax.substring(nameStart, colonPos)
        var typeDef = syntax.substring(colonPos + 1, pos)

        if (isOptional && name.startsWith("<") && typeDef.endsWith(">")) {
            name = name.substring(1)
            typeDef = typeDef.substring(0, typeDef.length - 1)
        }

        require(ARGUMENT_NAME.matches(name)) {
            "Argument name '$name' at position $argStart must match [A-Za-z_][A-Za-z0-9_]*"
        }
        require(typeDef.isNotEmpty()) { "Argument '$name' has empty type at position $argStart" }

        pos++

        return SyntaxNode.Argument(name, typeDef, isOptional)
    }

    private fun skipWhitespace() {
        while (pos < syntax.length && syntax[pos] == ' ') pos++
    }
}

/** Every syntax starts with a literal: a command's root, or the first word of a subcommand. */
internal fun requireLiteralFirst(nodes: List<SyntaxNode>, message: () -> String) =
    require(nodes.firstOrNull() is SyntaxNode.Literal, message)

fun generateCommandPaths(syntax: String): List<List<SyntaxNode>> {
    val nodes = SyntaxParser(syntax).parse()

    val names = nodes.filterIsInstance<SyntaxNode.Argument>().map { it.name }
    val duplicate = names.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }?.key
    require(duplicate == null) { "Argument name '$duplicate' is used more than once in '$syntax'." }

    requireLiteralFirst(nodes) { "Command syntax '$syntax' must start with a literal" }

    for (node in nodes) {
        if (node is SyntaxNode.Argument) {
            if (node.isChoice) parseChoiceOptions(node.typeDef) else parseTypeSpec(node.typeDef)
        }
    }

    val text = nodes.indexOfFirst { it is SyntaxNode.Argument && it.typeDef.trim() == "text" }
    require(text < 0 || text == nodes.lastIndex) {
        "A text argument takes the rest of the line; nothing can follow it in '$syntax'"
    }

    var optionalStarted = false
    for (node in nodes) {
        if (node is SyntaxNode.Argument) {
            if (node.isOptional) {
                optionalStarted = true
            } else if (optionalStarted) {
                throw IllegalArgumentException("Required argument '${node.name}' cannot follow optional arguments.")
            }
        }
    }

    // The exact expansion, summed over the prefixes the optional arguments produce: the builder drops optionals
    // from the right, so a choice behind a dropped optional does not multiply. Computed before building anything,
    // so a huge expansion is rejected without allocating it. Each step stops at the cap, so the counts cannot
    // overflow into passing the check.
    val optionalIndices = nodes.indices.filter { i ->
        (nodes[i] as? SyntaxNode.Argument)?.isOptional == true
    }
    var count = 0L
    for (keepCount in 0..optionalIndices.size) {
        val omit = optionalIndices.drop(keepCount).toSet()
        var expanded = 1L
        for ((index, node) in nodes.withIndex()) {
            if (index in omit) continue
            if (node is SyntaxNode.Argument && node.isChoice) {
                expanded = cappedProduct(expanded, parseChoiceOptions(node.typeDef).size.toLong())
            }
        }
        count = minOf(count + expanded, MAX_VARIANTS + 1L)
        require(count <= MAX_VARIANTS) { "Syntax '$syntax' expands to more than $MAX_VARIANTS variants" }
    }
    return buildSyntaxVariants(nodes).flatMap(::expandChoices)
}

/** [a] * [b], clamped to [MAX_VARIANTS] + 1: the cap is checked on the result, so saturating is enough. */
private fun cappedProduct(a: Long, b: Long): Long =
    if (a > MAX_VARIANTS + 1L || b > MAX_VARIANTS + 1L) MAX_VARIANTS + 1L
    else minOf(a * b, MAX_VARIANTS + 1L)

private const val CHOICE_PREFIX = "choice="
private val ARGUMENT_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

/** Most paths one syntax may expand to: every optional prefix, times the alternatives of the choices it keeps. */
const val MAX_VARIANTS = 128

/** `choice=a,b` options; each must be a single non-blank word, because each becomes a Brigadier literal. */
internal fun parseChoiceOptions(typeDef: String): List<String> {
    val options = typeDef.removePrefix(CHOICE_PREFIX).split(",").map { it.trim() }
    require(options.all { it.isNotEmpty() }) { "choice type has an empty option in '$typeDef'" }
    options.firstOrNull { it.any(Char::isWhitespace) }?.let {
        throw IllegalArgumentException("choice option '$it' contains a space; options are single words")
    }
    options.firstOrNull { option -> option.any { it in "<>[]:" } }?.let {
        throw IllegalArgumentException("choice option '$it' must not contain any of < > [ ] :")
    }
    require(options.toSet().size == options.size) { "choice type has duplicate options in '$typeDef'" }
    return options
}

/** Replaces every choice argument by its alternatives (cartesian product when there are several). */
private fun expandChoices(variant: List<SyntaxNode>): List<List<SyntaxNode>> {
    var variants: List<List<SyntaxNode>> = listOf(emptyList())
    for (node in variant) {
        variants = if (node is SyntaxNode.Argument && node.isChoice) {
            val options = parseChoiceOptions(node.typeDef)
            variants.flatMap { prefix -> options.map { prefix + SyntaxNode.Choice(node.name, it) } }
        } else {
            variants.map { it + node }
        }
    }
    return variants
}

private fun buildSyntaxVariants(nodes: List<SyntaxNode>): List<List<SyntaxNode>> {
    val optionalIndices = nodes.indices.filter { i ->
        val arg = nodes[i] as? SyntaxNode.Argument
        arg != null && arg.isOptional
    }

    if (optionalIndices.isEmpty()) return listOf(nodes)

    return (0..optionalIndices.size).map { keepCount ->
        val omit = optionalIndices.drop(keepCount).toSet()
        nodes.filterIndexed { index, _ -> index !in omit }
    }
}
