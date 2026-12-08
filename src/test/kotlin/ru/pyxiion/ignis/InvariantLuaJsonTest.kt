package ru.pyxiion.ignis

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import ru.pyxiion.ignis.storage.LuaJson
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.lib.jse.JsePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * What `StorageTest` leaves unpinned about [LuaJson]: the exact list/object boundary,
 * the integer-key regex on the reading side, the double/long split, the per-depth cycle
 * stack, the error-path vocabulary, the `special` hook and type fidelity on a round trip.
 */
class InvariantLuaJsonTest {
    private val state = JsePlatform.standardState()

    private fun lua(src: String): LuaTable = state.load("return $src", "t").call().checktable()

    /** A Lua function value (never called) for the "cannot be stored" paths. */
    private fun fn(): LuaValue = state.load("return 1", "f")

    private fun roundTrip(table: LuaTable): LuaTable =
        LuaJson.fromJson(JsonParser.parseString(LuaJson.toJson(table).toString())).checktable()

    private fun keys(o: JsonObject): Set<String> = o.keySet()

    // ── 1. a list is exactly the keys 1..n, n >= 1 ────────────────

    @Test
    fun `a list with a hole before its last element is an object`() {
        val o = LuaJson.toJson(lua("{1, 2, nil, 4}")).asJsonObject
        assertEquals(setOf("1", "2", "4"), keys(o))
        assertEquals(1, o.get("1").asInt)
        assertEquals(2, o.get("2").asInt)
        assertEquals(4, o.get("4").asInt)
    }

    @Test
    fun `list keys plus a string key is an object`() {
        val o = LuaJson.toJson(lua("{[1] = 'a', [2] = 'b', name = 'x'}")).asJsonObject
        assertEquals(setOf("1", "2", "name"), keys(o))
        assertEquals("a", o.get("1").asString)
        assertEquals("b", o.get("2").asString)
        assertEquals("x", o.get("name").asString)
    }

    @Test
    fun `a table that starts at key zero is an object`() {
        val o = LuaJson.toJson(lua("{[0] = 'x', [1] = 'y'}")).asJsonObject
        assertEquals(setOf("0", "1"), keys(o))
        assertEquals("x", o.get("0").asString)
        assertEquals("y", o.get("1").asString)
    }

    // ── 2. INT_KEY on the reading side ───────────────────────────

    @Test
    fun `only canonical in-range integer object keys become integer keys`() {
        val t = LuaJson.fromJson(
            JsonParser.parseString("""{"1":"a","01":"b","1.0":"c","2147483648":"d","-7":"e"}""")
        ).checktable()

        assertEquals(LuaValue.TSTRING, t.get(1).type())
        assertEquals("a", t.get(1).tojstring())
        assertTrue(t.get("1").isnil(), "\"1\" must not also exist as a string key")

        assertEquals("b", t.get("01").tojstring())
        assertEquals("c", t.get("1.0").tojstring())

        val outOfIntRange = t.get("2147483648")
        assertEquals(LuaValue.TSTRING, outOfIntRange.type())
        assertEquals("d", outOfIntRange.tojstring())

        assertEquals("e", t.get(-7).tojstring())
    }

    @Test
    fun `int range boundaries are the only place the integer-key regex cuts off`() {
        val t = LuaJson.fromJson(
            JsonParser.parseString("""{"2147483647":"max","-2147483648":"min","0":"z","-0":"nz"}""")
        ).checktable()

        assertEquals("max", t.get(Int.MAX_VALUE).tojstring())
        assertEquals("min", t.get(Int.MIN_VALUE).tojstring())
        // "-0" also matches the regex and parses to 0, so it lands on the same integer key: the
        // later entry wins and no "-0" string key survives.
        assertTrue(t.get("-0").isnil(), "\"-0\" must not survive as a string key")
        assertEquals("nz", t.get(0).tojstring())
    }

    // ── 3. numbers: toLong only inside the exact double range ────

    @Test
    fun `signed zero never reaches the encoder as a double`() {
        // LuaDouble.valueOf folds -0.0 into the integer 0 (cast, then compare), so this VM
        // cannot hold a signed-zero double at all: the encoder never has to preserve "-0.0".
        val negZero = LuaValue.valueOf(-0.0)
        assertTrue(negZero.isint())
        assertEquals(0, negZero.toint())

        val data = lua("{x = -0.0, y = 1 / -math.huge}")
        assertTrue(data.get("x").isint())
        assertTrue(data.get("y").isint())

        val o = LuaJson.toJson(data).asJsonObject
        assertEquals("0", o.get("x").toString())
        assertEquals("0", o.get("y").toString())
    }

    @Test
    fun `integral doubles inside the long range become integers and outside stay doubles`() {
        val data = lua("{small = 2^62, edge = 9.3e18, huge = 1e300, min = -2^63}")
        val o = LuaJson.toJson(data).asJsonObject

        assertEquals(4611686018427387904L, o.get("small").asLong)
        assertIs<Long>(o.get("small").asNumber)

        // 9.3e18 > 2^63: toLong() would saturate, so the encoder must keep it a double.
        assertIs<Double>(o.get("edge").asNumber)
        assertEquals(9.3e18, o.get("edge").asDouble)

        assertIs<Double>(o.get("huge").asNumber)
        assertEquals(1e300, o.get("huge").asDouble)

        // -2^63 is Long.MIN_VALUE, the lowest value the long branch accepts (its lower bound is inclusive).
        assertIs<Long>(o.get("min").asNumber)
        assertEquals(Long.MIN_VALUE, o.get("min").asLong)

        // 2^63 - 1024 is the largest double still inside the exclusive upper bound; the old literal excluded it.
        val top = LuaJson.toJson(lua("{n = 2^63 - 1024}")).asJsonObject
        assertIs<Long>(top.get("n").asNumber)
        assertEquals(9223372036854774784L, top.get("n").asLong)

        val back = roundTrip(data)
        assertEquals(4611686018427387904.0, back.get("small").todouble())
        assertEquals(9.3e18, back.get("edge").todouble())
        assertTrue(!back.get("edge").isint())
        assertEquals(1e300, back.get("huge").todouble())
        assertEquals(-9.223372036854776E18, back.get("min").todouble())

        // Re-encoding the parsed document yields the same JSON shapes, so nothing widened or narrowed.
        val again = LuaJson.toJson(back).asJsonObject
        assertEquals(o.keySet(), again.keySet())
        assertEquals("4611686018427387904", again.get("small").toString())
        assertIs<Double>(again.get("edge").asNumber)
        assertEquals(9.3e18, again.get("edge").asDouble)
        assertEquals(1e300, again.get("huge").asDouble)
        assertEquals(-9.223372036854776E18, again.get("min").asDouble)
    }

    // ── 4. the cycle stack is per depth, not global ──────────────

    @Test
    fun `the same table at two different depths is not a cycle`() {
        val shared = lua("{1, 2}")
        val inner = LuaTable()
        inner.set("a", shared)
        val data = LuaTable()
        data.set("a", shared)
        data.set("b", inner)

        val o = LuaJson.toJson(data).asJsonObject
        assertEquals("[1,2]", o.get("a").toString())
        assertEquals("[1,2]", o.get("b").asJsonObject.get("a").toString())
    }

    @Test
    fun `a self reference at depth three reports the full nesting`() {
        val b = LuaTable()
        b.set("self", b)
        val a = LuaTable()
        a.set("b", b)
        val data = LuaTable()
        data.set("a", a)

        val e = assertFailsWith<LuaError> { LuaJson.toJson(data) }
        assertEquals("data.a.b.self: cyclic reference", e.message)
    }

    // ── 5. keyName / childPath vocabulary ────────────────────────

    @Test
    fun `an integer key is addressed with brackets in the error path`() {
        val data = LuaTable()
        data.set(3, fn())
        val e = assertFailsWith<LuaError> { LuaJson.toJson(data) }
        assertEquals("data[3]: function", e.message)
    }

    @Test
    fun `an identifier key is addressed with a dot in the error path`() {
        val data = LuaTable()
        data.set("shop", fn())
        val e = assertFailsWith<LuaError> { LuaJson.toJson(data) }
        assertEquals("data.shop: function", e.message)
    }

    @Test
    fun `any other string key is quoted in the error path`() {
        val data = LuaTable()
        data.set("a-b", fn())
        val e = assertFailsWith<LuaError> { LuaJson.toJson(data) }
        assertEquals("data[\"a-b\"]: function", e.message)
    }

    // ── 6. the special hook ──────────────────────────────────────

    @Test
    fun `a special hook returning null leaves the normal encoding intact`() {
        val data = lua("{a = 1, b = {c = {d = 2}}}")
        var seen = 0
        val nullHook: (LuaTable) -> JsonElement? = { seen++; null }

        val o = LuaJson.toJson(data, "data", nullHook).asJsonObject
        assertEquals(1, o.get("a").asInt)
        assertEquals(2, o.get("b").asJsonObject.get("c").asJsonObject.get("d").asInt)
        // the root and the two nested tables; scalars are never passed to the hook
        assertEquals(3, seen)
    }

    @Test
    fun `a special hook result replaces the normal encoding of that table only`() {
        val data = lua("{a = 1, b = {c = {d = 2}}}")
        val leafHook: (LuaTable) -> JsonElement? = { t ->
            if (t.get("d").optint(0) == 2) JsonPrimitive("leaf") else null
        }

        val o = LuaJson.toJson(data, "data", leafHook).asJsonObject
        assertEquals(1, o.get("a").asInt)
        val c = o.get("b").asJsonObject.get("c")
        assertTrue(c.isJsonPrimitive)
        assertEquals("leaf", c.asString)
    }

    // ── 7. round-trip fidelity of every JSON-representable value ──

    @Test
    fun `booleans strings nesting and int-keyed tables round-trip with the same types`() {
        val text = "he said \"hi\"\n\u00e9\u00fc \u2713"
        val data = lua("{flag = true, list = {1, 2, {3}}, obj = {shop = {10, 20, 30}}}")
        data.set("text", LuaValue.valueOf(text))

        val encoded = LuaJson.toJson(data)
        assertTrue(encoded.asJsonObject.get("obj").asJsonObject.get("shop").isJsonArray)

        val back = roundTrip(data)

        assertEquals(LuaValue.TBOOLEAN, back.get("flag").type())
        assertTrue(back.get("flag").toboolean())

        assertEquals(LuaValue.TSTRING, back.get("text").type())
        assertEquals(text, back.get("text").tojstring())

        assertEquals(LuaValue.TTABLE, back.get("list").type())
        assertTrue(back.get("list").get(1).isint())
        assertEquals(1, back.get("list").get(1).toint())
        assertEquals(2, back.get("list").get(2).toint())
        assertEquals(LuaValue.TTABLE, back.get("list").get(3).type())
        assertEquals(3, back.get("list").get(3).get(1).toint())

        val shop = back.get("obj").get("shop")
        assertEquals(LuaValue.TTABLE, shop.type())
        assertTrue(shop.get(1).isint())
        assertEquals(10, shop.get(1).toint())
        assertEquals(20, shop.get(2).toint())
        assertEquals(30, shop.get(3).toint())

        assertEquals(encoded, LuaJson.toJson(back))
    }
}
