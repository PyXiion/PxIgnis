package ru.pyxiion.ignis.commands

import com.mojang.brigadier.Command
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.CommandSyntaxException
import net.minecraft.commands.CommandSourceStack
import net.minecraft.network.chat.Component
import ru.pyxiion.ignis.api.AsyncLib
import ru.pyxiion.ignis.api.wrapper.PlayerWrap
import ru.pyxiion.ignis.checkPermission
import ru.pyxiion.ignis.luaVarFunction
import ru.pyxiion.ignis.resumeOrThrow
import ru.pyxiion.ignis.runtime.ScriptErrors
import ru.pyxiion.ignis.toLuaValue
import ru.pyxiion.ignis.types.LuaArgumentType
import ru.pyxiion.ignis.unwrap
import ru.pyxiion.ignis.wrapObject
import ru.pyxiion.luanova.vm2.*
import ru.pyxiion.luanova.vm2.LuaValue.NIL

/**
 * `register { syntax, run = ... }` and `handle:sub { ... }`. Nothing here keeps a [LuaState]: it is taken from
 * [stateProvider] when a command runs. The per-reload state ([cooldowns], the run-less handles) is cleared by [reset].
 */
class CommandRegistrar(
    private val commandManager: LuaCommandManager,
    private val stateProvider: () -> LuaState,
    private val asyncLib: AsyncLib,
) {
    private val cooldowns = CommandCooldowns()

    /** Handles without `run` of this load: they get a generated help in [finish]. */
    private val groups = ArrayList<CommandSpec>()

    /** `ctx` of a running command (`ctx:reply`, `ctx:fail`); the wrapped object is the command source. */
    private val contextMeta = methods(
        "reply" to { args ->
            val source = args.arg(1).unwrap<CommandSourceStack>()
            val text = args.arg(2).tojstring()
            if (!senderGone(source)) source.sendSuccess(java.util.function.Supplier { Component.literal(text) }, false)
            NIL
        },
        "fail" to { args -> throw CommandFailure(args.arg(2).tojstring()) },
    )

    private val handleMeta = methods(
        "sub" to { args ->
            checkOpen()
            val parent = args.arg(1).unwrap<CommandSpec>()
            val spec = parseSpec(args.arg(2), parent, "sub")
            install(spec)
            parent.children.add(spec)
            handleOf(spec)
        },
    )

    val registerFunction = luaVarFunction { args ->
        checkOpen()
        require(args.narg() == 1) { "register takes one table: register { \"syntax\", run = function(ctx) ... end }" }
        val spec = parseSpec(args.arg(1), null, "register")
        install(spec)
        handleOf(spec)
    }

    /** Forgets per-reload state; called when scripts reload. */
    fun reset() {
        cooldowns.clear()
        groups.clear()
    }

    /**
     * Called once scripts have loaded, before the commands go live: adds the generated help of every handle that
     * has subcommands but no `run`. Returns the handles that have neither.
     */
    fun finish(): List<String> {
        val problems = ArrayList(CommandSpec.emptyGroups(groups))
        for (spec in groups.filter { it.children.isNotEmpty() }) {
            val helpCommand = Command<CommandSourceStack> { ctx -> help(ctx, spec) }
            // The help entry must carry the handle's own argument types: the trie creates every argument node of a
            // path, and a group registers no entry of its own, so nothing else would create them. The types only
            // have to parse (`getValue` would fail on an empty map); the help executor reads no argument.
            val argTypes = spec.argTypes.mapValues { ArgumentTypes.resolveType(it.value) }
                .mapValues { commandManager.brigadierType(it.value) }
            val entries = spec.entries<CommandSourceStack>(
                argTypes,
                executor = { helpCommand },
                grantsVisibility = false,
                checksPermission = false,
            )
            try {
                addEntries(spec, entries, "command /${spec.syntax}")
            } catch (e: IllegalArgumentException) {
                problems += e.message.orEmpty()
            }
        }
        groups.clear()
        return problems
    }

    private fun checkOpen() = check(commandManager.open) { REGISTER_LATE }

    private fun methods(vararg fns: Pair<String, (Varargs) -> Varargs>): LuaTable {
        val index = LuaTable()
        fns.forEach { (name, f) -> index.set(name, luaVarFunction(f)) }
        return LuaTable().also { it.set("__index", index) }
    }

    private fun handleOf(spec: CommandSpec): LuaValue = wrapObject(handleMeta, "command", spec)

    private fun parseSpec(value: LuaValue, parent: CommandSpec?, what: String): CommandSpec {
        require(value.istable()) { "$what takes a table: $what { \"syntax\", run = function(ctx) ... end }" }
        try {
            return CommandSpec.parse(value.checktable(), parent)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("$what: ${e.message}", e)
        }
    }

    private fun install(spec: CommandSpec) {
        val run = spec.run
        val argTypes = spec.argTypes.mapValues { ArgumentTypes.resolveType(it.value) }
        val entries = if (run == null) emptyList() else {
            val brigadierTypes = argTypes.mapValues { commandManager.brigadierType(it.value) }
            spec.entries<CommandSourceStack>(
                brigadierTypes,
                executor = { nodes -> Command { ctx -> execute(ctx, spec, run, nodes, argTypes) } },
                suggestions = { nodes ->
                    spec.suggest
                        .filterKeys { name -> nodes.any { it is SyntaxNode.Argument && it.name == name } }
                        .mapValues { (name, source) -> suggestionProvider(name, spec, source, nodes, argTypes) }
                },
            )
        }
        addEntries(spec, entries, if (spec.root === spec) "register" else "sub")
        if (run == null) groups.add(spec)
    }

    /** Adds [entries] to the command tree; a rejected add throws, with [what] in front of the reason. */
    private fun addEntries(spec: CommandSpec, entries: List<CommandTrie.Entry<CommandSourceStack>>, what: String) {
        try {
            commandManager.add(spec.root, spec.rootNames, entries)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("$what: ${e.message}", e)
        }
    }

    private fun execute(
        ctx: CommandContext<CommandSourceStack>,
        spec: CommandSpec,
        run: LuaFunction,
        variant: List<SyntaxNode>,
        types: Map<String, LuaArgumentType>,
    ): Int {
        val source = ctx.source
        val input = ctx.input
        try {
            when (val entry = cooldowns.enter(spec, source.player?.uuid, spec.anySource, spec.cooldown) {
                contextTable(ctx, variant, types)
            }) {
                CommandCooldowns.Entry.NotPlayer -> {
                    source.sendFailure(Component.literal("This command can only be run by a player."))
                    return 0
                }
                is CommandCooldowns.Entry.Blocked -> {
                    val seconds = "%.1f".format(java.util.Locale.ROOT, entry.remainingMillis / 1000.0)
                    source.sendFailure(Component.literal("Wait $seconds s before using this command again."))
                    return 0
                }
                is CommandCooldowns.Entry.Go -> {
                    val thread = LuaThread(stateProvider(), run)
                    val gen = asyncLib.generation
                    thread.resumeHandler = LuaThread.ResumeHandler { t, args ->
                        asyncLib.dispatch {
                            if (gen == asyncLib.generation) resumeCommand(t, args, source, input, entry.refund)
                        }
                    }
                    if (resumeCommand(thread, entry.args, source, input, entry.refund)) return 1
                }
            }
        } catch (e: CommandSyntaxException) {
            throw e
        } catch (e: Throwable) {
            report(e, source, input)
        }
        return 0
    }

    /**
     * Resumes a command's coroutine, also when `async` resumes it after the executor has returned. Returns false when
     * it failed: the failure is reported, and [refund] gives the cooldown back for a `ctx:fail`.
     */
    private fun resumeCommand(
        thread: LuaThread,
        args: Varargs,
        source: CommandSourceStack,
        input: String,
        refund: () -> Unit,
    ): Boolean {
        try {
            thread.resumeOrThrow(args)
            return true
        } catch (e: Throwable) {
            if (report(e, source, input)) refund()
            return false
        }
    }

    /** A player sender who left the server while a handler was suspended gets no messages. */
    private fun senderGone(source: CommandSourceStack): Boolean {
        val player = source.player ?: return false
        return source.server.playerList.getPlayer(player.uuid) == null
    }

    /**
     * `ctx:fail` is shown to the source and is not a script error; anything else is, and is also logged.
     * Returns whether [error] was a `ctx:fail`.
     */
    private fun report(error: Throwable, source: CommandSourceStack, input: String): Boolean {
        val failure = error.asCommandFailure()
        if (failure != null) {
            if (!senderGone(source)) source.sendFailure(Component.literal(failure.text))
            return true
        }
        if (!senderGone(source)) {
            source.sendFailure(
                Component.literal(
                    if (error is LuaError) "The command failed because of a script error. Tell an administrator."
                    else "The command failed with an unexpected error. Tell an administrator."
                )
            )
        }
        ScriptErrors.error("command /$input", error)
        return false
    }

    /** `ctx` of a running command: `player`, `args`, `reply`, `fail`. */
    private fun contextTable(
        ctx: CommandContext<CommandSourceStack>,
        variant: List<SyntaxNode>,
        types: Map<String, LuaArgumentType>,
    ): LuaTable {
        val args = LuaSuggestions.argsOf(variant) { name -> toLuaValue(types.getValue(name).getArg(ctx, name)) }
        return commandCtxTable(ctx, args, wrapObject(contextMeta, "command_context", ctx.source))
    }

    /** A command's `ctx` table: `player` (for a player source) and `args`. Fills [table] when given. */
    private fun commandCtxTable(
        ctx: CommandContext<CommandSourceStack>,
        args: LuaTable,
        table: LuaTable = LuaTable(),
    ): LuaTable {
        ctx.source.player?.let { table.rawset("player", PlayerWrap.wrap(it)) }
        table.rawset("args", args)
        return table
    }

    private fun suggestionProvider(
        argName: String,
        spec: CommandSpec,
        source: LuaValue,
        variant: List<SyntaxNode>,
        types: Map<String, LuaArgumentType>,
    ) = LuaSuggestions.provider<CommandSourceStack>(
        argName = argName,
        typeName = parseTypeSpec(spec.argTypes.getValue(argName)).name,
        source = source,
        variant = variant,
        read = { ctx, name -> toLuaValue(types.getValue(name).getArg(ctx, name)) },
        makeContext = { ctx, args, typed ->
            commandCtxTable(ctx, args).also { it.rawset("typed", LuaValue.valueOf(typed)) }
        },
        callFunction = { fn, ctxValue ->
            val thread = LuaThread(stateProvider(), fn)
            thread.resumeHandler = LuaThread.ResumeHandler { _, _ -> } // a suggestion cannot wait
            val result = thread.resumeOrThrow(ctxValue)
            if (thread.status != "dead") throw LuaError("a suggestion function must not yield")
            result.arg(2)
        },
        onError = { ScriptErrors.error("suggestions for '$argName' of /${spec.syntax}", it) },
    )

    /** The generated help of a handle without `run`: the subcommands the sender may use. */
    private fun help(ctx: CommandContext<CommandSourceStack>, spec: CommandSpec): Int {
        val source = ctx.source
        val lines = spec.children.filter { canUse(it, source) }.map { sub ->
            "/${sub.syntax}" + (sub.description?.let { " — $it" } ?: "")
        }
        if (lines.isEmpty()) {
            source.sendFailure(Component.literal("You cannot use any subcommand of /${spec.syntax}."))
            return 0
        }
        source.sendSuccess(java.util.function.Supplier { Component.literal(lines.joinToString("\n")) }, false)
        return 1
    }

    private fun canUse(spec: CommandSpec, source: CommandSourceStack): Boolean {
        if (spec.permission != null && !source.checkPermission(spec.permission)) return false
        if (spec.run == null) return spec.children.any { canUse(it, source) }
        return source.player != null || spec.anySource
    }
}
