package ru.pyxiion.ignis.commands

import java.util.UUID

/** Per-player, per-handle command cooldowns. Cleared on script reload. */
class CommandCooldowns(private val nowMillis: () -> Long = System::currentTimeMillis) {
    private val lastUse = HashMap<Pair<Any, UUID>, Long>()

    /** What [enter] decided. */
    sealed interface Entry<out A> {
        /** The source has no player and the command does not take [CommandSpec.anySource]. */
        data object NotPlayer : Entry<Nothing>

        /** Still cooling down; the timer was not restarted. */
        data class Blocked(val remainingMillis: Long) : Entry<Nothing>

        /** The handler may run with [args]. [refund] gives the cooldown back (`ctx:fail`). */
        class Go<A>(val args: A, val refund: () -> Unit) : Entry<A>
    }

    /**
     * The gate in front of a handler. Order: refuse a source without a player, parse the arguments (errors
     * propagate and cost nothing), then charge the cooldown. Sources without a player are not limited.
     * The permission was checked before this is called.
     */
    fun <A> enter(handle: Any, player: UUID?, anySource: Boolean, seconds: Double, parseArgs: () -> A): Entry<A> {
        if (player == null && !anySource) return Entry.NotPlayer
        val args = parseArgs()
        if (player == null) return Entry.Go(args) {}
        val remaining = acquire(handle, player, seconds)
        if (remaining > 0) return Entry.Blocked(remaining)
        return Entry.Go(args) { lastUse.remove(handle to player) }
    }

    /**
     * Starts the cooldown of [command] for [player] and returns 0, or returns the milliseconds still to wait
     * (the cooldown is not restarted then). [seconds] <= 0 never blocks.
     */
    fun acquire(command: Any, player: UUID, seconds: Double): Long {
        if (seconds <= 0.0) return 0
        val now = nowMillis()
        val key = command to player
        val last = lastUse[key]
        if (last != null) {
            val remaining = last + (seconds * 1000).toLong() - now
            if (remaining > 0) return remaining
        }
        lastUse[key] = now
        return 0
    }

    fun clear() = lastUse.clear()
}
