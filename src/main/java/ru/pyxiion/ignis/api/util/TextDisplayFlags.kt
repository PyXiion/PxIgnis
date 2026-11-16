package ru.pyxiion.ignis.api.util

import net.minecraft.world.entity.Display.BillboardConstraints
import net.minecraft.world.entity.Display.TextDisplay
import ru.pyxiion.luanova.vm2.LuaError

/**
 * Text display settings shared by holograms and `world:display`: alignment and billboard names, and the shadow and
 * see-through bits. A parser takes the caller's error for an unknown name, so each caller keeps its own wording.
 */
internal object TextDisplayFlags {
    fun parseAlign(s: String, unknown: (String) -> LuaError): TextDisplay.Align = when (s) {
        "left" -> TextDisplay.Align.LEFT
        "right" -> TextDisplay.Align.RIGHT
        "center" -> TextDisplay.Align.CENTER
        else -> throw unknown(s)
    }

    fun parseBillboard(s: String, unknown: (String) -> LuaError): BillboardConstraints = when (s) {
        "fixed" -> BillboardConstraints.FIXED
        "vertical" -> BillboardConstraints.VERTICAL
        "horizontal" -> BillboardConstraints.HORIZONTAL
        "center" -> BillboardConstraints.CENTER
        else -> throw unknown(s)
    }

    fun setAlign(e: TextDisplay, align: TextDisplay.Align) {
        val cleared = e.flags.toInt() and TextDisplay.FLAG_ALIGN_LEFT.toInt().inv() and
            TextDisplay.FLAG_ALIGN_RIGHT.toInt().inv()
        e.flags = when (align) {
            TextDisplay.Align.LEFT -> cleared or TextDisplay.FLAG_ALIGN_LEFT.toInt()
            TextDisplay.Align.RIGHT -> cleared or TextDisplay.FLAG_ALIGN_RIGHT.toInt()
            TextDisplay.Align.CENTER -> cleared
        }.toByte()
    }

    fun hasShadow(e: TextDisplay): Boolean = hasFlag(e, TextDisplay.FLAG_SHADOW)

    fun setShadow(e: TextDisplay, on: Boolean) = setFlag(e, TextDisplay.FLAG_SHADOW, on)

    fun hasSeeThrough(e: TextDisplay): Boolean = hasFlag(e, TextDisplay.FLAG_SEE_THROUGH)

    fun setSeeThrough(e: TextDisplay, on: Boolean) = setFlag(e, TextDisplay.FLAG_SEE_THROUGH, on)

    private fun hasFlag(e: TextDisplay, flag: Byte): Boolean = (e.flags.toInt() and flag.toInt()) != 0

    private fun setFlag(e: TextDisplay, flag: Byte, on: Boolean) {
        val current = e.flags.toInt()
        e.flags = (if (on) current or flag.toInt() else current and flag.toInt().inv()).toByte()
    }
}
