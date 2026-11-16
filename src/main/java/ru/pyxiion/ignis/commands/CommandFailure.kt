package ru.pyxiion.ignis.commands

import ru.pyxiion.luanova.vm2.LuaError

/**
 * `ctx:fail(text)`: a deliberate, user-facing failure of a command. It is not a script bug, so it never reaches
 * `ScriptErrors`; the executor and the async resume path both turn it into a red message to the command source.
 */
class CommandFailure(val text: String) : LuaError(text)

/** The [CommandFailure] behind [this], looking through wrapping errors; null when the error is something else. */
fun Throwable?.asCommandFailure(): CommandFailure? {
    var e = this
    var depth = 0
    while (e != null && depth++ < 16) {
        if (e is CommandFailure) return e
        e = e.cause
    }
    return null
}
