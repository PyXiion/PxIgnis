package ru.pyxiion.ignis.commands

import com.mojang.brigadier.Command
import com.mojang.brigadier.LiteralMessage
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.tree.LiteralCommandNode

/**
 * Everything scripts registered, as a plain tree that is turned into Brigadier nodes by [build]. Registration rules
 * live here (no Minecraft types, so they are unit-tested against a plain `CommandDispatcher`):
 *
 * - A node is visible to a sender who may run any command beneath it; the executor of each command checks that
 *   command's own permission, so a permission never leaks onto another handle sharing the node.
 * - One position holds literals or a single argument; a literal and an argument cannot share a name, an argument
 *   position has one name and one type, one completion source and one executor.
 *
 * [add] is atomic: it changes the tree only if every entry is accepted. [S] is the command source type.
 */
class CommandTrie<S>(private val allowed: (source: S, permission: String) -> Boolean) {
    /** One Brigadier path of a command: a syntax variant, or an alias of it. */
    class Entry<S>(
        val nodes: List<SyntaxNode>,
        /** The handle; variants and aliases of one handle share it. */
        val owner: Any,
        val argTypes: Map<String, ArgumentType<*>>,
        /** null: everyone. */
        val permission: String?,
        val executor: Command<S>,
        val suggestions: Map<String, SuggestionProvider<S>> = emptyMap(),
        /** False for generated help: its permission must not make a prefix visible to everyone. */
        val grantsVisibility: Boolean = true,
        /** False when the executor decides who may use it (generated help). */
        val checksPermission: Boolean = true,
    )

    private class Node<S>(val name: String, val isArgument: Boolean) {
        val literals = LinkedHashMap<String, Node<S>>()
        var argument: Node<S>? = null
        var type: ArgumentType<*>? = null
        var typeSpec: TypeSpec? = null
        var suggestOwner: Any? = null
        var suggestion: SuggestionProvider<S>? = null
        var executor: Command<S>? = null
        var executorPermission: String? = null
        var checksPermission = true
        val visibility = LinkedHashSet<String?>()

        fun copy(): Node<S> {
            val c = Node<S>(name, isArgument)
            literals.forEach { (k, v) -> c.literals[k] = v.copy() }
            c.argument = argument?.copy()
            c.type = type
            c.typeSpec = typeSpec
            c.suggestOwner = suggestOwner
            c.suggestion = suggestion
            c.executor = executor
            c.executorPermission = executorPermission
            c.checksPermission = checksPermission
            c.visibility.addAll(visibility)
            return c
        }
    }

    private var root = Node<S>("", false)

    fun add(entries: List<Entry<S>>) {
        val next = root.copy()
        entries.forEach { apply(next, it) }
        root = next
    }

    fun clear() {
        root = Node("", false)
    }

    private fun apply(root: Node<S>, entry: Entry<S>) {
        var current = root
        val path = StringBuilder()
        for (node in entry.nodes) {
            val parentPath = "/" + path.toString().trim()
            val child: Node<S>
            when (node) {
                is SyntaxNode.Argument -> {
                    val spec = parseTypeSpec(node.typeDef)
                    require(!current.literals.containsKey(node.name)) {
                        "Argument '${node.name}' of $parentPath has the same name as a literal at that position"
                    }
                    val existing = current.argument
                    if (existing == null) {
                        child = Node(node.name, true)
                        child.type = entry.argTypes.getValue(node.name)
                        child.typeSpec = spec
                        current.argument = child
                    } else {
                        require(existing.name == node.name) {
                            "$parentPath already takes an argument named '${existing.name}'; '${node.name}' cannot share its position"
                        }
                        require(existing.typeSpec == spec) {
                            "Argument '${node.name}' of $parentPath is both '${existing.typeSpec}' and '$spec' in different registrations"
                        }
                        child = existing
                    }
                    entry.suggestions[node.name]?.let { provider ->
                        require(child.suggestOwner == null || child.suggestOwner === entry.owner) {
                            "Argument '${node.name}' of $parentPath has suggestions from two registrations"
                        }
                        child.suggestOwner = entry.owner
                        if (child.suggestion == null) child.suggestion = provider
                    }
                    path.append(" <").append(node.name).append('>')
                }
                is SyntaxNode.Literal, is SyntaxNode.Choice -> {
                    val name = if (node is SyntaxNode.Literal) node.value else (node as SyntaxNode.Choice).value
                    require(current.argument?.name != name) {
                        "Literal '$name' of $parentPath has the same name as an argument at that position"
                    }
                    child = current.literals.getOrPut(name) { Node(name, false) }
                    path.append(' ').append(name)
                }
            }
            if (entry.grantsVisibility) child.visibility.add(entry.permission)
            current = child
        }
        require(current.executor == null) { "Command '/${path.toString().trim()}' is already registered" }
        current.executor = entry.executor
        current.executorPermission = entry.permission
        current.checksPermission = entry.checksPermission
    }

    /** The root literals as Brigadier nodes. */
    fun build(): Map<String, LiteralCommandNode<S>> =
        root.literals.mapValues { (_, node) -> (builder(node) as LiteralArgumentBuilder<S>).build() }

    @Suppress("UNCHECKED_CAST")
    private fun builder(node: Node<S>): ArgumentBuilder<S, *> {
        val visibility = node.visibility.toSet()
        val executor = node.executor
        val permission = node.executorPermission.takeIf { node.checksPermission }
        fun <B : ArgumentBuilder<S, B>> decorate(b: B): B {
            b.requires { source -> null in visibility || visibility.any { allowed(source, it!!) } }
            if (executor != null) {
                b.executes { ctx ->
                    if (permission != null && !allowed(ctx.source, permission)) throw NO_PERMISSION.create()
                    executor.run(ctx)
                }
            }
            node.literals.values.forEach { b.then(builder(it)) }
            node.argument?.let { b.then(builder(it)) }
            return b
        }
        return if (node.isArgument) {
            val b = RequiredArgumentBuilder.argument<S, Any>(node.name, node.type as ArgumentType<Any>)
            node.suggestion?.let { b.suggests(it) }
            decorate(b)
        } else {
            decorate(LiteralArgumentBuilder.literal<S>(node.name))
        }
    }

    private companion object {
        val NO_PERMISSION = SimpleCommandExceptionType(LiteralMessage("You do not have permission to use this command."))
    }
}
