package ru.pyxiion.ignis.api.wrapper

import ru.pyxiion.ignis.wrapObject
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket
import net.minecraft.network.protocol.game.ClientboundResetScorePacket
import net.minecraft.network.protocol.game.ClientboundSetScorePacket
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket
import net.minecraft.world.scores.Scoreboard
import net.minecraft.world.scores.criteria.ObjectiveCriteria
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.Objective
import net.minecraft.server.level.ServerPlayer
import net.minecraft.network.chat.Component
import ru.pyxiion.luanova.vm2.LuaFunction
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.ignis.api.MetaTableRegistry
import ru.pyxiion.ignis.api.manager.SidebarManager
import ru.pyxiion.ignis.api.util.Reactive
import ru.pyxiion.ignis.api.util.metaTable
import ru.pyxiion.ignis.toLuaArray
import ru.pyxiion.ignis.unwrap
import java.util.Optional

class SidebarWrapper(val player: ServerPlayer, initialTitle: String) {
    private val objectiveName = "pxrp_${player.uuid.toString().take(8)}"
    private val localScoreboard = Scoreboard()
    private val objective: Objective
    private val lines = LinkedHashMap<Int, String>()
    private var lastSentSlots = emptySet<Int>()
    var title: String = initialTitle
        private set
    var visible: Boolean = false
        private set

    init {
        objective = localScoreboard.addObjective(
            objectiveName,
            ObjectiveCriteria.DUMMY,
            Component.literal(initialTitle),
            ObjectiveCriteria.RenderType.INTEGER,
            false,
            null
        )
    }

    private val reactive = Reactive("sidebar")
    private val lua: LuaTable = wrapObject(MetaTableRegistry.SIDEBAR, "sidebar", this)

    fun toLuaValue(): LuaValue = lua

    private class Content(val title: String, val lines: List<String>)

    private fun content() = Content(title, lines.entries.sortedBy { it.key }.map { it.value })

    private fun contentTable(c: Content): LuaValue = LuaTable().also {
        it.rawset("title", LuaValue.valueOf(c.title))
        it.rawset("lines", c.lines.map(LuaValue::valueOf).toLuaArray())
    }

    /** Runs [block] and tells the `:watch` listeners when it changed the title or the lines. */
    private fun mutate(block: () -> Unit) {
        if (!reactive.hasWatchers) return block()
        val old = content()
        block()
        val new = content()
        if (old.title != new.title || old.lines != new.lines) reactive.fire({ contentTable(new) }, { contentTable(old) })
    }

    /** `sidebar.title = v`: a string, or a Ref/function the title follows. */
    fun assignTitle(v: LuaValue) {
        reactive.textSlot("title", v) { setTitle(it) }
    }

    /** `sidebar.lines = v`: a table of strings/Refs/functions (one binding per slot), or a Ref/function yielding a table. */
    fun assignLines(v: LuaValue) {
        reactive.lineTable(v, { i, s -> setLine(i, s) }, { list ->
            setLinesRaw(list.withIndex().associate { (i, s) -> i + 1 to s })
        })
    }

    /** `sidebar:setLine(n, v)`: replaces whatever drove that slot. */
    fun assignLine(line: Int, v: LuaValue) {
        Reactive.checkLine(line, v)
        reactive.unbind("lines")
        reactive.text("line:$line", v) { setLine(line, it) }
    }

    fun watch(fn: LuaFunction): LuaValue = reactive.watch(fn)

    fun setTitle(text: String) = mutate {
        title = text
        objective.displayName = Component.literal(text)
        if (visible) {
            player.connection.send(
                ClientboundSetObjectivePacket(objective, ClientboundSetObjectivePacket.METHOD_CHANGE)
            )
        }
    }

    fun setLine(line: Int, text: String) = mutate {
        val previous = lines.put(line, text)
        if (visible && previous != text) {
            if (previous != null) resendLine(line) else resendLines()
        }
    }

    private fun setLinesRaw(map: Map<Int, String>) = mutate {
        if (visible) resetAllSlots()
        lines.clear()
        lines.putAll(map)
        if (visible) resendLines()
    }

    fun show() {
        if (visible) return
        visible = true
        player.connection.send(
            ClientboundSetObjectivePacket(objective, ClientboundSetObjectivePacket.METHOD_ADD)
        )
        resendLines()
        player.connection.send(
            ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, objective)
        )
    }

    fun hide() {
        if (!visible) return
        visible = false
        player.connection.send(
            ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, null as Objective?)
        )
    }

    fun destroy() {
        SidebarManager.unregister(this)
        destroyInternals()
    }

    internal fun destroyInternals() {
        reactive.clear()
        if (visible) {
            player.connection.send(
                ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, null as Objective?)
            )
        }
        player.connection.send(
            ClientboundSetObjectivePacket(objective, ClientboundSetObjectivePacket.METHOD_REMOVE)
        )
    }

    private fun slotName(line: Int) = "_s$line"

    private fun resetAllSlots() {
        for (slot in lastSentSlots) {
            player.connection.send(
                ClientboundResetScorePacket(slotName(slot), objectiveName)
            )
        }
    }

    private fun resendLines() {
        resetAllSlots()
        lastSentSlots = lines.keys.toSet()
        val sorted = lines.entries.sortedBy { it.key }
        val size = sorted.size
        for ((idx, entry) in sorted.withIndex()) {
            sendScore(entry.key, entry.value, size - idx)
        }
    }

    /** The slot set is unchanged, so every score stays where it is: only this line's text goes out. */
    private fun resendLine(line: Int) {
        val sorted = lines.keys.sorted()
        sendScore(line, lines.getValue(line), sorted.size - sorted.indexOf(line))
    }

    private fun sendScore(line: Int, text: String, score: Int) {
        player.connection.send(
            ClientboundSetScorePacket(
                slotName(line),
                objectiveName,
                score,
                Optional.of(Component.literal(text)),
                Optional.empty()
            )
        )
    }

    companion object {
        private val BUILT = metaTable<SidebarWrapper> {
            prop(
                "title",
                get = { Reactive.track(lua); LuaValue.valueOf(title) },
                set = { v -> assignTitle(v) }
            )
            prop(
                "lines",
                get = {
                    Reactive.track(lua)
                    lines.entries.sortedBy { it.key }.map { LuaValue.valueOf(it.value) }.toLuaArray()
                },
                set = { v -> assignLines(v) }
            )
            prop("visible") { LuaValue.valueOf(visible) }
            prop("lineCount") { LuaValue.valueOf(lines.size) }

            method("setLine") { args ->
                val self = args.arg(1).checktable()
                val wrapper = self.unwrap<SidebarWrapper>()
                wrapper.assignLine(args.arg(2).checkint(), args.arg(3))
                LuaValue.NIL
            }

            method("watch") { args ->
                val wrapper = args.arg(1).checktable().unwrap<SidebarWrapper>()
                wrapper.watch(args.arg(2).checkfunction())
            }

            method("show") { args ->
                args.arg(1).checktable().unwrap<SidebarWrapper>().show()
                LuaValue.NIL
            }

            method("hide") { args ->
                args.arg(1).checktable().unwrap<SidebarWrapper>().hide()
                LuaValue.NIL
            }

            method("destroy") { args ->
                args.arg(1).checktable().unwrap<SidebarWrapper>().destroy()
                LuaValue.NIL
            }
        }

        fun initMeta(meta: LuaTable) {
            BUILT.apply(meta)
        }
    }
}
