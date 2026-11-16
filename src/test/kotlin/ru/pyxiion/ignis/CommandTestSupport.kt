package ru.pyxiion.ignis

import ru.pyxiion.ignis.api.RefLib
import ru.pyxiion.ignis.commands.CommandFailure
import ru.pyxiion.ignis.commands.CommandSpec
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaTable

/** Evaluates the Lua table constructor [constructor], e.g. `{ "cmd", run = function() end }`, in this state. */
internal fun LuaState.tableOf(constructor: String): LuaTable = load("return $constructor", "t").call().checktable()

/** Parses a `register` table; [parent] is the group the table is a subcommand of. */
internal fun LuaState.specOf(constructor: String, parent: CommandSpec? = null): CommandSpec =
    CommandSpec.parse(tableOf(constructor), parent)

/** Defines `fail(msg)`, which throws a [CommandFailure] carrying [text], or carrying `msg` when [text] is null. */
internal fun LuaState.installFail(text: String? = null) {
    globals.set("fail", luaVarFunction { throw CommandFailure(text ?: it.arg(1).tojstring()) })
}

/** Defines the `ref` module, as a script sees it. */
internal fun LuaState.installRef() {
    globals.set("ref", RefLib { _, _ -> }.module)
}
