package ru.pyxiion.ignis

import kotlin.test.Test
import kotlin.test.assertEquals
import ru.pyxiion.ignis.commands.ArgumentTypes
import ru.pyxiion.ignis.commands.RANGED_TYPES
import ru.pyxiion.ignis.commands.SIMPLE_TYPES

class ArgumentTypesTest {
    @Test
    fun `syntax accepts exactly the names ArgumentTypes provides`() {
        assertEquals(SIMPLE_TYPES + RANGED_TYPES, ArgumentTypes.builtinNames)
    }
}
