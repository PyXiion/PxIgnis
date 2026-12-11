package ru.pyxiion.ignis.api.wrapper

import ru.pyxiion.ignis.Platform
import ru.pyxiion.ignis.wrapObject
import net.minecraft.world.entity.Display.TextDisplay
import net.minecraft.network.chat.Component
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaFunction
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.ignis.api.MetaTableRegistry
import ru.pyxiion.ignis.api.manager.HologramManager
import ru.pyxiion.ignis.api.util.Reactive
import ru.pyxiion.ignis.api.util.TextDisplayFlags
import ru.pyxiion.ignis.api.util.metaTable
import ru.pyxiion.ignis.toLuaArray
import ru.pyxiion.ignis.unwrap


/**
 * A script-owned hologram. The Lua table is created once; when the chunk holding the entity is reloaded the
 * entity object changes, so [rebind] swaps `__pxrp_object` inside the same table and scripts keep their handle.
 */
class HologramWrapper(entity: TextDisplay) {
    internal var entity: TextDisplay = entity
        private set

    private val lua: LuaTable = newTable(entity)

    private val reactive = Reactive("hologram")

    fun toLuaValue(): LuaValue = lua

    /** Replaces the text and tells the `:watch` listeners (new, old) when it differs. */
    private fun setText(text: String) {
        val old = entity.text.string
        if (old == text) return
        entity.text = Component.literal(text)
        reactive.fire({ LuaValue.valueOf(text) }, { LuaValue.valueOf(old) })
    }

    private fun lineList(): MutableList<String> = entity.text.string.split("\n").toMutableList()

    private fun setLineRaw(index: Int, text: String) {
        val lines = lineList()
        while (lines.size < index) lines.add("")
        lines[index - 1] = text
        setText(lines.joinToString("\n"))
    }

    /** `hologram.text = v`: a string, or a Ref/function the text follows. */
    fun assignText(v: LuaValue) {
        if (Reactive.isTextSource(v)) reactive.unbindPrefix("line")
        reactive.textSlot("text", v) { setText(it) }
    }

    /** `hologram.lines = v`: a table of strings/Refs/functions (one binding per line), or a Ref/function yielding a table. */
    fun assignLines(v: LuaValue) {
        reactive.unbind("text")
        reactive.lineTable(v, { i, s -> setLineRaw(i, s) }, { setText(it.joinToString("\n")) })
    }

    /** `hologram:setLine(n, v)`: replaces whatever drove that line. */
    fun assignLine(index: Int, v: LuaValue) {
        Reactive.checkLine(index, v)
        reactive.unbind("lines")
        reactive.unbind("text")
        reactive.text("line:$index", v) { setLineRaw(index, it) }
    }

    fun watch(fn: LuaFunction): LuaValue = reactive.watch(fn)

    internal fun rebind(newEntity: TextDisplay) {
        entity = newEntity
        lua.rawset("__pxrp_object", LuaValue.userdataOf(newEntity))
    }

    internal fun destroyInternals() {
        reactive.clear()
        if (!entity.isRemoved) entity.discard()
    }

    fun destroy() {
        destroyInternals()
        HologramManager.unregister(this)
    }

    companion object {
        /** Options of `world:spawnHologram`, applied through the property setters. */
        val OPTION_KEYS = listOf("alignment", "billboard", "lineWidth", "background", "opacity", "shadow", "seeThrough", "glowing")

        private fun newTable(entity: TextDisplay): LuaTable {
            return wrapObject(MetaTableRegistry.HOLOGRAM, "hologram", entity)
        }

        /** A text display this runtime did not create: same properties, no manager entry. */
        fun untracked(entity: TextDisplay): LuaValue = newTable(entity)
        private val BUILT by lazy {
            metaTable<TextDisplay> {
                inherit(EntityWrap.BUILT)

                prop(
                    "text",
                    get = { track(this); LuaValue.valueOf(text.string) },
                    set = { v -> assignText(this, v) }
                )
                prop(
                    "lines",
                    get = {
                        track(this)
                        text.string.split("\n").map(LuaValue::valueOf).toLuaArray()
                    },
                    set = { v -> assignLines(this, v) }
                )
                prop(
                    "alignment",
                    get = { LuaValue.valueOf(TextDisplay.getAlign(flags).serializedName) },
                    set = { v ->
                        val align = TextDisplayFlags.parseAlign(v.tojstring()) {
                            LuaError("Неизвестное выравнивание '$it' (допустимо: left, center, right)")
                        }
                        TextDisplayFlags.setAlign(this, align)
                    }
                )
                prop(
                    "billboard",
                    get = { LuaValue.valueOf(billboardConstraints.serializedName) },
                    set = { v ->
                        billboardConstraints = TextDisplayFlags.parseBillboard(v.tojstring()) {
                            LuaError("Неизвестный billboard '$it' (допустимо: fixed, vertical, horizontal, center)")
                        }
                    }
                )
                prop(
                    "lineWidth",
                    get = { LuaValue.valueOf(lineWidth) },
                    set = { v -> Platform.host.setDisplayLineWidth(this, v.checkint()) }
                )
                prop(
                    "background",
                    get = { LuaValue.valueOf(backgroundColor) },
                    set = { v -> Platform.host.setDisplayBackground(this, v.checkint()) }
                )
                prop(
                    "opacity",
                    get = { LuaValue.valueOf(textOpacity.toInt() and 0xFF) },
                    set = { v -> textOpacity = v.checkint().toByte() }
                )
                prop(
                    "shadow",
                    get = { LuaValue.valueOf(TextDisplayFlags.hasShadow(this)) },
                    set = { v -> TextDisplayFlags.setShadow(this, v.toboolean()) }
                )
                prop(
                    "seeThrough",
                    get = { LuaValue.valueOf(TextDisplayFlags.hasSeeThrough(this)) },
                    set = { v -> TextDisplayFlags.setSeeThrough(this, v.toboolean()) }
                )
                prop(
                    "glowing",
                    get = { LuaValue.valueOf(isCurrentlyGlowing) },
                    set = { v -> setGlowingTag(v.toboolean()) }
                )

                method("setLine") { args ->
                    val e = args.arg(1).checktable().unwrap<TextDisplay>()
                    owner(e).assignLine(args.arg(2).checkint(), args.arg(3))
                    LuaValue.NIL
                }

                method("watch") { args ->
                    val e = args.arg(1).checktable().unwrap<TextDisplay>()
                    owner(e).watch(args.arg(2).checkfunction())
                }

                method("destroy") { args ->
                    val self = args.arg(1).checktable()
                    val e = self.unwrap<TextDisplay>()
                    val wrapper = HologramManager.get(e.uuid) ?: return@method LuaValue.NIL
                    wrapper.destroy()
                    LuaValue.NIL
                }
            }
        }

        /** The script-owned hologram of [e]; reactive features need one (a text display found by other means has none). */
        private fun owner(e: TextDisplay): HologramWrapper =
            HologramManager.get(e.uuid) ?: throw LuaError("this text display is not a script-owned hologram")

        private fun track(e: TextDisplay) {
            HologramManager.get(e.uuid)?.let { Reactive.track(it.toLuaValue()) }
        }

        private fun assignText(e: TextDisplay, v: LuaValue) {
            val owner = HologramManager.get(e.uuid)
            if (owner != null) owner.assignText(v) else e.text = Component.literal(v.checkjstring())
        }

        private fun assignLines(e: TextDisplay, v: LuaValue) {
            val owner = HologramManager.get(e.uuid)
            if (owner != null) { owner.assignLines(v); return }
            val list = Reactive.elements(v.checktable()).filter { it.isstring() }.map { it.tojstring() }
            e.text = Component.literal(list.joinToString("\n"))
        }

        fun initMeta(meta: LuaTable) {
            BUILT.apply(meta)
        }
    }
}

internal object HologramDefaults {
    const val BACKGROUND = 0x40000000
    const val LINE_WIDTH = 200
}
