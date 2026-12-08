package ru.pyxiion.ignis

import ru.pyxiion.ignis.preload.DimensionSpec
import ru.pyxiion.ignis.preload.FlatLayer
import ru.pyxiion.ignis.preload.Generator
import ru.pyxiion.ignis.preload.Sky
import ru.pyxiion.ignis.preload.SpecError
import ru.pyxiion.luanova.vm2.LuaState
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.compiler.LuaC
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Boundaries of the `preload.dimension` validation, built both directly and through [DimensionSpec.parse]. */
class InvariantDimensionSpecTest {
    private val blocks = setOf("minecraft:stone", "minecraft:dirt")

    private fun spec(
        id: String = "t:r",
        generator: Generator = Generator.Void,
        biome: String = DimensionSpec.DEFAULT_BIOME,
        minY: Int = DimensionSpec.DEFAULT_MIN_Y,
        height: Int = DimensionSpec.DEFAULT_HEIGHT,
        sky: Sky = DimensionSpec.DEFAULT_SKY,
    ) = DimensionSpec(id = id, generator = generator, biome = biome, minY = minY, height = height, sky = sky)

    private fun accepting(s: DimensionSpec) = s.validate { it in blocks }

    private fun rejecting(s: DimensionSpec): String =
        assertFailsWith<SpecError> { s.validate { it in blocks } }.message!!

    private fun flat(vararg layers: Pair<String, Int>) = Generator.Flat(layers.map { FlatLayer(it.first, it.second) })

    private fun lua(src: String): LuaValue {
        val state = LuaState()
        LuaC.install(state)
        LuaState.setCurrent(state)
        return state.load("return $src", "t").checkfunction().call()
    }

    private fun parse(id: String, opts: String) = DimensionSpec.parse(LuaValue.valueOf(id), lua(opts)) { it in blocks }

    // 1. min_y boundaries.

    @Test
    fun `min_y -2032 is the inclusive lower limit`() {
        accepting(spec(minY = -2032))
    }

    @Test
    fun `min_y -2048 is below the lower limit`() {
        assertTrue("min_y" in rejecting(spec(minY = -2048)))
    }

    @Test
    fun `min_y 2031 is rejected because the limit also requires 16-block alignment`() {
        // MAX_Y_LIMIT is the vanilla bound, not an accepted value: min_y must also be a multiple of 16, so
        // 2016 is the largest accepted min_y and 2032 (the next multiple) is already out of range.
        assertTrue("multiple of 16" in rejecting(spec(minY = 2031)))
    }

    @Test
    fun `min_y 2016 is the largest accepted value`() {
        accepting(spec(minY = 2016, height = 16))
        assertTrue("min_y" in rejecting(spec(minY = 2032, height = 16)))
    }

    @Test
    fun `min_y 2032 is above the upper limit`() {
        assertTrue("min_y" in rejecting(spec(minY = 2032, height = 16)))
    }

    // 1. height boundaries.

    @Test
    fun `height 16 is the inclusive lower limit`() {
        accepting(spec(height = 16))
    }

    @Test
    fun `height 0 is below the lower limit`() {
        assertTrue("height" in rejecting(spec(height = 0)))
    }

    @Test
    fun `height 4064 is the inclusive upper limit only from a low min_y`() {
        accepting(spec(minY = -2032, height = 4064))
        // 4064 is legal on its own, but 0 + 4064 breaks the combined limit.
        assertTrue("min_y + height" in rejecting(spec(height = 4064)))
    }

    @Test
    fun `height 4080 is above the upper limit`() {
        assertTrue("height" in rejecting(spec(minY = -2032, height = 4080)))
    }

    // 2. The sum limit is independent of the individual range checks.

    @Test
    fun `min_y + height may equal 2032 exactly`() {
        accepting(spec(minY = 2016, height = 16))
        accepting(spec(minY = -2032, height = 4064))
    }

    @Test
    fun `fields that are each legal are rejected when their sum overflows`() {
        // 16 and 2032 are each in range, so only the sum check can reject 16 + 2032 = 2048.
        val message = rejecting(spec(minY = 16, height = 2032))
        assertTrue("min_y + height" in message)
        assertTrue("2048" in message)
        // 2016 is the largest legal min_y; 2016 + 32 = 2048 too, with 32 a legal height.
        assertTrue("min_y + height" in rejecting(spec(minY = 2016, height = 32)))
    }

    @Test
    fun `a total of 2033 cannot be reached and is rejected`() {
        // Both operands must be multiples of 16, so every legal sum is a multiple of 16: 2033 is unreachable.
        // The rejection comes from the field rule (2017 is not a multiple of 16), not the sum rule.
        assertTrue("multiple of 16" in rejecting(spec(minY = 2017, height = 16)))
        assertTrue("multiple of 16" in rejecting(spec(minY = 0, height = 2033)))
    }

    // 3. Flat generator layers.

    @Test
    fun `flat needs at least one layer`() {
        assertTrue("at least one layer" in rejecting(spec(generator = flat())))
    }

    @Test
    fun `flat layer thickness must be positive`() {
        assertTrue("at least 1" in rejecting(spec(generator = flat("minecraft:stone" to 0))))
        assertTrue("at least 1" in rejecting(spec(generator = flat("minecraft:stone" to -1))))
    }

    @Test
    fun `flat layer block must exist`() {
        assertTrue("does not exist" in rejecting(spec(generator = flat("minecraft:nope" to 1))))
        // blockExists is consulted for every layer, not only the first one.
        assertTrue("does not exist" in rejecting(spec(generator = flat("minecraft:stone" to 1, "minecraft:nope" to 1))))
    }

    @Test
    fun `flat total thickness may equal height exactly`() {
        accepting(spec(height = 16, generator = flat("minecraft:stone" to 16)))
    }

    @Test
    fun `a void generator runs no flat layer checks`() {
        // The empty-layer and thickness checks are Flat-only: Void accepts the same height with no layers.
        accepting(spec(height = 16, generator = Generator.Void))
    }

    @Test
    fun `flat total thickness overflow must not bypass the height limit`() {
        // Regression: total is a Long (DimensionSpec.kt:64), so two Int.MAX_VALUE layers sum to 4294967294
        // and the height check rejects the spec instead of wrapping to a negative total.
        assertFailsWith<SpecError> {
            spec(generator = flat("minecraft:stone" to Int.MAX_VALUE, "minecraft:dirt" to Int.MAX_VALUE))
                .validate { it in blocks }
        }
    }

    // 4. ambientLight NaN.

    @Test
    fun `NaN ambient light is rejected although every comparison is false`() {
        val message = rejecting(spec(sky = Sky(time = null, ambientLight = Float.NaN, skylight = true, ceiling = false)))
        assertTrue("ambient_light" in message)
        // The range boundaries themselves stay inclusive.
        accepting(spec(sky = DimensionSpec.DEFAULT_SKY.copy(ambientLight = 0f)))
        accepting(spec(sky = DimensionSpec.DEFAULT_SKY.copy(ambientLight = 1f)))
    }

    // 5. validateId keys the minecraft ban off the dimension id only.

    @Test
    fun `the minecraft namespace is allowed for the biome but not for the dimension id`() {
        accepting(spec(biome = "minecraft:plains"))
        assertTrue("must not use the 'minecraft' namespace" in rejecting(spec(id = "minecraft:rift")))
    }

    @Test
    fun `a biome without a colon is rejected`() {
        val message = rejecting(spec(biome = "plains"))
        assertTrue("biome" in message)
        assertTrue("namespaced" in message)
    }

    // 6. Lua-side parsing.

    @Test
    fun `nil options leave every default untouched`() {
        // Stronger than PreloadDimensionTest's `defaults`: a nil options table must never reach a flat-layer
        // block lookup, i.e. it is materialized as an empty table, not probed for keys.
        var asked = false
        val s = DimensionSpec.parse(LuaValue.valueOf("t:r"), LuaValue.NIL) { asked = true; false }
        assertEquals(DimensionSpec("t:r"), s)
        assertTrue(!asked)
    }

    @Test
    fun `an empty options table parses to the defaults`() {
        // The other nil-tolerant input: an empty table must take every default rather than fail a lookup.
        assertEquals(DimensionSpec("t:r"), parse("t:r", "{}"))
    }

    @Test
    fun `an unknown key under sky is reported against sky`() {
        val message = assertFailsWith<SpecError> { parse("t:r", "{sky={foo=1}}") }.message!!
        assertTrue(message.startsWith("sky:"), message)
    }
}
