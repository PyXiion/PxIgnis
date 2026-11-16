package ru.pyxiion.ignis.commands

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import ru.pyxiion.ignis.api.RefLib
import ru.pyxiion.luanova.vm2.LuaFunction
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue

/** Suggestion sources of `register { suggest = { arg = source } }`: a `core:ref` Ref, a function or a plain list. */
object LuaSuggestions {
    fun validate(argName: String, source: LuaValue) {
        require(source is RefLib.Ref || source is LuaFunction || source is LuaTable) {
            "suggest.$argName must be a list, a Ref or a function, got ${source.typename()}"
        }
    }

    /**
     * Evaluates [source] at completion time. The check order is Ref, function, table (a Ref is itself a table).
     * [callFunction] runs a function source; it is only used for functions.
     */
    fun evaluate(source: LuaValue, callFunction: (LuaFunction) -> LuaValue): List<String> {
        val list = when (source) {
            is RefLib.Ref -> source.peek()
            is LuaFunction -> callFunction(source)
            else -> source
        }
        if (list !is LuaTable) return emptyList()
        val out = ArrayList<String>()
        for (i in 1..list.length()) {
            val entry = list.get(i)
            if (!entry.isnil()) out.add(entry.tojstring())
        }
        return out
    }

    /** Most entries sent to the client for one completion. */
    const val MAX_SUGGESTIONS = 100

    /** Types whose value is one token, so a suggestion containing a space could never be entered. */
    private val SINGLE_TOKEN = setOf("word", "player", "entity")

    /**
     * The `args` table for [variant]: each argument [read] gives a value for, and each `choice` literal, in order.
     * Stops before the argument named [until]. A null from [read] leaves that argument out.
     */
    fun argsOf(variant: List<SyntaxNode>, until: String? = null, read: (String) -> LuaValue?): LuaTable {
        val args = LuaTable()
        for (node in variant) {
            when (node) {
                is SyntaxNode.Argument -> {
                    if (node.name == until) break
                    read(node.name)?.let { args.set(node.name, it) }
                }
                is SyntaxNode.Choice -> args.set(node.argName, LuaValue.valueOf(node.value))
                is SyntaxNode.Literal -> {}
            }
        }
        return args
    }

    /**
     * The Brigadier provider for [argName]. [makeContext] wraps the `args` and the text `typed` so far for this argument into the function's `ctx`;
     * [callFunction] runs a function source and returns its result (it must not yield). Entries of a list or Ref are
     * filtered by the typed prefix (a function's are not); for single-token types those with spaces are dropped; at
     * most [MAX_SUGGESTIONS] are sent. A `ctx:fail` is ignored, other
     * errors go to [onError]; either way nothing is suggested.
     */
    fun <S> provider(
        argName: String,
        typeName: String,
        source: LuaValue,
        variant: List<SyntaxNode>,
        read: (CommandContext<S>, String) -> LuaValue?,
        makeContext: (CommandContext<S>, LuaTable, String) -> LuaValue,
        callFunction: (LuaFunction, LuaValue) -> LuaValue,
        onError: (Throwable) -> Unit,
    ) = SuggestionProvider<S> { ctx, builder ->
        try {
            val typed = builder.remaining
            val entries = evaluate(source) { fn ->
                val args = argsOf(variant, until = argName) { name -> try { read(ctx, name) } catch (_: Exception) { null } }
                callFunction(fn, makeContext(ctx, args, typed))
            }
            // Lists and Refs are filtered by prefix; a function decides what matches `ctx.typed` itself.
            val prefix = typed.lowercase()
            val filterByPrefix = source !is LuaFunction || source is RefLib.Ref
            entries
                .filter { typeName !in SINGLE_TOKEN || ' ' !in it }
                .filter { !filterByPrefix || it.lowercase().startsWith(prefix) }
                .take(MAX_SUGGESTIONS)
                .forEach { builder.suggest(it) }
        } catch (e: Throwable) {
            if (e.asCommandFailure() == null) onError(e)
        }
        builder.buildFuture()
    }
}
