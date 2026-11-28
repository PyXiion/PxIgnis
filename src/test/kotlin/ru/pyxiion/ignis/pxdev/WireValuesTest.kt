package ru.pyxiion.ignis.pxdev

import com.google.gson.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.Varargs
import ru.pyxiion.luanova.vm2.lib.VarArgFunction

class WireValuesTest {

    @Test
    fun `numbers and numeric strings keep their Lua type across the wire`() {
        val encoded = WireValues.encode(
            args(LuaValue.valueOf(7), LuaValue.valueOf("7"), LuaValue.valueOf(7.5), LuaValue.valueOf("7.5"))
        )

        assertTrue(encoded.values.get(0).asJsonPrimitive.isNumber)
        assertEquals(7, encoded.values.get(0).asInt)
        assertTrue(encoded.values.get(1).asJsonPrimitive.isString)
        assertEquals("7", encoded.values.get(1).asString)
        assertTrue(encoded.values.get(2).asJsonPrimitive.isNumber)
        assertEquals(7.5, encoded.values.get(2).asDouble)
        assertTrue(encoded.values.get(3).asJsonPrimitive.isString)
        assertEquals("7.5", encoded.values.get(3).asString)

        val decoded = WireValues.decodeValues(encoded.values)
        assertEquals(LuaValue.TNUMBER, decoded.arg(1).type())
        assertEquals(7.0, decoded.arg(1).todouble())
        assertEquals(LuaValue.TSTRING, decoded.arg(2).type())
        assertEquals("7", decoded.arg(2).tojstring())
        assertEquals(LuaValue.TNUMBER, decoded.arg(3).type())
        assertEquals(7.5, decoded.arg(3).todouble())
        assertEquals(LuaValue.TSTRING, decoded.arg(4).type())
        assertEquals("7.5", decoded.arg(4).tojstring())
    }

    @Test
    fun `false and top-level nil survive the wire array`() {
        val encoded = WireValues.encode(args(LuaValue.FALSE, LuaValue.NIL, LuaValue.TRUE))

        assertEquals(3, encoded.values.size())
        assertFalse(encoded.values.get(0).asBoolean)
        assertTrue(encoded.values.get(1).isJsonNull)
        assertTrue(encoded.values.get(2).asBoolean)

        val decoded = WireValues.decodeValues(encoded.values)
        assertEquals(LuaValue.TBOOLEAN, decoded.arg(1).type())
        assertFalse(decoded.arg(1).toboolean())
        assertTrue(decoded.arg(2).isnil())
        assertEquals(LuaValue.TBOOLEAN, decoded.arg(3).type())
        assertTrue(decoded.arg(3).toboolean())

        assertEquals(0, WireValues.encode(LuaValue.NONE).values.size())
        assertEquals(0, WireValues.decodeValues(JsonArray()).narg())
    }

    @Test
    fun `arrays and maps compose with nil and booleans in order`() {
        val inner = LuaTable().apply {
            rawset(1, LuaValue.valueOf("a"))
            rawset(2, LuaValue.TRUE)
            rawset(3, LuaValue.FALSE)
        }
        val root = LuaTable().apply {
            rawset("items", inner)
            rawset("empty", LuaTable())
            rawset("count", LuaValue.valueOf(2))
        }

        val encoded = WireValues.encode(args(root)).values.get(0).asJsonObject
        val items = encoded.getAsJsonArray("items")
        assertEquals(3, items.size())
        assertEquals("a", items.get(0).asString)
        assertTrue(items.get(1).asBoolean)
        assertFalse(items.get(2).asBoolean)
        assertEquals(2, encoded.get("count").asInt)
        assertTrue(encoded.getAsJsonObject("empty").entrySet().isEmpty())

        val decoded = WireValues.decode(encoded).checktable()
        val decodedItems = decoded.get("items").checktable()
        assertEquals("a", decodedItems.get(1).tojstring())
        assertEquals(LuaValue.TBOOLEAN, decodedItems.get(2).type())
        assertTrue(decodedItems.get(2).toboolean())
        assertTrue(decoded.get("empty").istable())
        assertEquals(2, decoded.get("count").toint())
    }

    @Test
    fun `sparse and mixed tables are rejected with their path`() {
        val sparse = LuaTable().apply {
            rawset(1, LuaValue.valueOf("a"))
            rawset(3, LuaValue.valueOf("c"))
        }
        val sparseError = assertFailsWith<LuaError> { WireValues.encode(args(sparse)) }
        assertTrue(sparseError.message!!.contains("values[1]"))
        assertTrue(sparseError.message!!.contains("table key"))

        val mixed = LuaTable().apply {
            rawset(1, LuaValue.valueOf("a"))
            rawset("name", LuaValue.valueOf("b"))
        }
        val mixedError = assertFailsWith<LuaError> { WireValues.encode(args(mixed)) }
        assertTrue(mixedError.message!!.contains("values[1]"))
        assertTrue(mixedError.message!!.contains("table key"))
    }

    @Test
    fun `wrappers metatables and cycles are rejected with native types`() {
        val wrapper = LuaTable().apply {
            rawset("__pxrp_object", LuaValue.userdataOf(Any()))
            rawset("__pxrp_type", LuaValue.valueOf("player"))
        }
        val wrapperError = assertFailsWith<LuaError> { WireValues.encode(args(wrapper)) }
        assertTrue(wrapperError.message!!.contains("values[1]"))
        assertTrue(wrapperError.message!!.contains("player wrapper"))

        val metatable = LuaTable().apply { setmetatable(LuaTable()) }
        val metatableError = assertFailsWith<LuaError> { WireValues.encode(args(metatable)) }
        assertTrue(metatableError.message!!.contains("values[1]"))
        assertTrue(metatableError.message!!.contains("metatable"))

        val cycle = LuaTable()
        cycle.rawset(1, cycle)
        val cycleError = assertFailsWith<LuaError> { WireValues.encode(args(cycle)) }
        assertTrue(cycleError.message!!.contains("values[1]"))

        val function = object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs = LuaValue.NONE
        }
        val functionError = assertFailsWith<LuaError> { WireValues.encode(args(function)) }
        assertTrue(functionError.message!!.contains("values[1]"))
        assertTrue(functionError.message!!.contains("function"))
    }

    @Test
    fun `image refs are results only and round-trip through the result decoder`() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val image = WireImage(bytes)
        val luaImage = image.toLua()

        val encoded = WireValues.encode(args(luaImage))
        assertEquals(1, encoded.images.size)
        assertSame(image, encoded.images[0])
        val reference = encoded.values.get(0).asJsonObject
        assertEquals(1, reference.get("\$image").asInt)

        val decoded = WireValues.decodeValues(encoded.values, encoded.images.map { it.bytes })
        assertTrue(decoded.arg(1).isuserdata())
        assertSame(bytes, (decoded.arg(1).touserdata() as WireImage).bytes)

        val decodeError = assertFailsWith<LuaError> { WireValues.decodeArguments(encoded.values) }
        assertTrue(decodeError.message!!.contains("args[1]"))
        assertTrue(decodeError.message!!.contains("image"))

        val encodeError = assertFailsWith<LuaError> { WireValues.encodeArguments(args(luaImage)) }
        assertTrue(encodeError.message!!.contains("args[1]"))
        assertTrue(encodeError.message!!.contains("image"))
    }

    @Test
    fun `image placeholder key is reserved in plain data`() {
        val reserved = LuaTable().apply { rawset("\$image", LuaValue.valueOf(1)) }
        val error = assertFailsWith<LuaError> { WireValues.encode(args(reserved)) }
        assertTrue(error.message!!.contains("values[1]"))
        assertTrue(error.message!!.contains("reserved"))
    }

    private fun args(vararg values: LuaValue): Varargs = LuaValue.varargsOf(arrayOf<LuaValue>(*values))
}
