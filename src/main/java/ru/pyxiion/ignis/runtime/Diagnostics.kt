package ru.pyxiion.ignis.runtime

/**
 * Bounded, process-wide diagnostic stream for the Lua workbench. It receives the same errors and warnings that
 * [ScriptErrors] reports, plus the startup/compile/load events that otherwise only reach the server log. Disabled
 * in normal play: [record] returns immediately and [ScriptErrors] does not install a sink.
 *
 * Sequence numbers start at 1 and never repeat for the lifetime of the process. A cursor is the next sequence
 * number, so a consumer can poll `since(cursor)` without missing or re-reading entries. When older entries have
 * been evicted, [Page.gap] is true and the page starts at the oldest retained entry.
 */
object Diagnostics {
    const val CAPACITY = 512

    data class Entry(
        val seq: Long,
        val severity: String,
        val instance: String,
        val context: String,
        val message: String,
        val source: String?,
    )

    data class Page(val entries: List<Entry>, val cursor: Long, val gap: Boolean)

    @Volatile
    var enabled: Boolean = false
        private set

    @Volatile
    var instance: String = ""
        private set

    private val lock = Any()
    private val entries = ArrayDeque<Entry>()
    private var nextSeq = 1L

    /** Starts capture for the process. Entries recorded before this call are not retained. */
    fun start(instance: String) {
        synchronized(lock) {
            this.instance = instance
            entries.clear()
            nextSeq = 1L
        }
        enabled = true
    }

    fun stop() {
        enabled = false
        synchronized(lock) {
            entries.clear()
            nextSeq = 1L
        }
    }

    fun record(severity: String, context: String, message: String, source: String? = null) =
        recordFrom(instance, severity, context, message, source)

    /** Records an entry produced by [emitter], which may be another home whose reply crossed the workbench. */
    fun recordFrom(emitter: String, severity: String, context: String, message: String, source: String? = null) {
        if (!enabled) return
        synchronized(lock) {
            entries.addLast(Entry(nextSeq++, severity, emitter.ifEmpty { instance }, context, message, source))
            while (entries.size > CAPACITY) entries.removeFirst()
        }
    }

    /** The next exclusive cursor. */
    fun mark(): Long = synchronized(lock) { nextSeq }

    /**
     * Entries with `seq >= cursor` (or all retained entries for a null cursor), at most [limit]. [Page.cursor] is the
     * next exclusive cursor; [Page.gap] says that the requested cursor was older than the retained window.
     */
    fun since(cursor: Long?, limit: Int = CAPACITY): Page = synchronized(lock) {
        val oldest = entries.firstOrNull()?.seq
        val gap = cursor != null && ((cursor > 0 && oldest != null && cursor < oldest) || cursor > nextSeq)
        val from = cursor?.coerceAtLeast(oldest ?: nextSeq) ?: oldest ?: nextSeq
        val page = ArrayList<Entry>(minOf(limit, entries.size))
        for (entry in entries) {
            if (entry.seq < from) continue
            if (page.size >= limit) break
            page += entry
        }
        Page(page, nextSeq, gap)
    }
}
