package ru.pyxiion.ignis.pxdev

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import ru.pyxiion.ignis.toLuaValue
import ru.pyxiion.luanova.vm2.LuaError
import ru.pyxiion.luanova.vm2.LuaTable
import ru.pyxiion.luanova.vm2.LuaValue
import ru.pyxiion.luanova.vm2.Varargs
import java.util.Collections
import java.util.IdentityHashMap

/**
 * The one strict Lua↔JSON codec shared by the workbench evaluator and `ext:pxdev`.
 *
 * Outgoing values are plain Lua data: nil, booleans, numbers, strings and tables. A table is either a compact
 * array (`1..n`, non-empty) or a string-keyed map; every entry is encoded, so holes, mixed keys and wrapper
 * metatables are errors instead of being dropped. [WireImage] userdata is a result artifact only. Incoming values
 * use the same shapes; `{"$image": n}` resolves only where a result can carry images.
 *
 * Errors name the path and the native Lua type, e.g. `values[2].owner: function cannot cross an authority
 * boundary`. The node, depth, string, array and image bounds are checked before the value they bound is built.
 */
object WireValues {
    class Encoded(val values: JsonArray, val images: List<WireImage>)

    const val MAX_RESULT_BYTES = 6 * 1024 * 1024
    const val MAX_IMAGE = 32 * 1024 * 1024
    const val MAX_TOTAL_IMAGE = 64 * 1024 * 1024
    const val MAX_IMAGES = 16
    const val MAX_NODES = 200_000
    const val MAX_DEPTH = 64
    const val MAX_ARRAY = 100_000

    /** Lua return values → JSON array and image artifacts. [allowImages] is false for remote-call arguments. */
    fun encode(values: Varargs, path: String = "values", allowImages: Boolean = true): Encoded {
        val budget = Budget()
        val images = if (allowImages) ArrayList<WireImage>() else null
        val encoded = JsonArray()
        for (index in 1..values.narg()) {
            encoded.add(encodeValue(values.arg(index), "$path[$index]", 0, budget, images))
        }
        return Encoded(encoded, images ?: emptyList())
    }

    /** Lua call arguments → JSON array. Image artifacts are rejected. */
    fun encodeArguments(args: Varargs, path: String = "args"): JsonArray =
        encode(args, path, allowImages = false).values

    /** JSON call arguments → Lua values. Image placeholders are rejected. */
    fun decodeArguments(args: JsonArray, path: String = "args"): Varargs =
        decodeValues(args, images = null, path = path)

    /** A reply value → Lua. [images] null rejects `{"$image": n}`; non-null resolves it 1-based. */
    fun decode(element: JsonElement, images: List<ByteArray>? = null, path: String = "value"): LuaValue =
        decodeValue(element, path, 0, Budget(), images)

    /** A values array → Lua values. One node/byte budget covers the whole array. */
    fun decodeValues(values: JsonArray, images: List<ByteArray>? = null, path: String = "values"): Varargs {
        if (values.size() == 0) return LuaValue.NONE
        val budget = Budget()
        val decoded = arrayOfNulls<LuaValue>(values.size())
        for (index in 0 until values.size()) {
            decoded[index] = decodeValue(values.get(index), "$path[${index + 1}]", 0, budget, images)
        }
        @Suppress("UNCHECKED_CAST")
        return LuaValue.varargsOf(decoded as Array<LuaValue>)
    }

    // ── Lua → wire ─────────────────────────────────────────────────────

    private class Budget {
        val active: MutableSet<LuaTable> = Collections.newSetFromMap(IdentityHashMap<LuaTable, Boolean>())
        var nodes = 0
        var stringBytes = 0L
        var imageBytes = 0L
    }

    private fun encodeValue(
        value: LuaValue,
        path: String,
        depth: Int,
        budget: Budget,
        images: MutableList<WireImage>?,
    ): JsonElement {
        if (depth > MAX_DEPTH) throw LuaError("$path: nested deeper than $MAX_DEPTH levels")
        if (++budget.nodes > MAX_NODES) throw LuaError("$path: more than $MAX_NODES values")
        return when (value.type()) {
            LuaValue.TNIL -> JsonNull.INSTANCE
            LuaValue.TBOOLEAN -> JsonPrimitive(value.toboolean())
            LuaValue.TNUMBER -> number(value, path)
            LuaValue.TSTRING -> {
                val text = value.tojstring()
                countText(text, path, budget)
                JsonPrimitive(text)
            }
            LuaValue.TTABLE -> table(value.checktable(), path, depth, budget, images)
            LuaValue.TUSERDATA -> image(value, path, budget, images)
            else -> throw LuaError("$path: ${value.typename()} cannot cross an authority boundary")
        }
    }

    private fun number(value: LuaValue, path: String): JsonPrimitive {
        val number = value.todouble()
        if (!number.isFinite()) throw LuaError("$path: non-finite number")
        return if (value.isint() && number >= Long.MIN_VALUE && number <= Long.MAX_VALUE) {
            JsonPrimitive(number.toLong())
        } else {
            JsonPrimitive(number)
        }
    }

    private fun table(
        table: LuaTable,
        path: String,
        depth: Int,
        budget: Budget,
        images: MutableList<WireImage>?,
    ): JsonElement {
        val objectMarker = table.rawget("__pxrp_object")
        if (!objectMarker.isnil()) {
            val type = table.rawget("__pxrp_type").takeIf { it.type() == LuaValue.TSTRING }?.tojstring() ?: "object"
            throw LuaError("$path: live $type wrapper cannot cross an authority boundary")
        }
        val metatable = table.getmetatable()
        if (metatable != null && !metatable.isnil()) {
            throw LuaError("$path: table with a metatable cannot cross an authority boundary")
        }
        if (!budget.active.add(table)) throw LuaError("$path: cyclic table")

        try {
            val entries = ArrayList<Pair<LuaValue, LuaValue>>()
            var key: LuaValue = LuaValue.NIL
            while (true) {
                val next = table.next(key)
                key = next.arg1()
                if (key.isnil()) break
                if (entries.size >= MAX_NODES) throw LuaError("$path: more than $MAX_NODES entries")
                entries.add(key to next.arg(2))
            }
            if (entries.isEmpty()) return JsonObject()

            var array = true
            for ((key, _) in entries) {
                if (key.type() != LuaValue.TNUMBER || !key.isint()) {
                    array = false
                    break
                }
                val index = key.toint()
                if (index < 1 || index > entries.size) {
                    array = false
                    break
                }
            }
            if (array) {
                if (entries.size > MAX_ARRAY) throw LuaError("$path: more than $MAX_ARRAY array entries")
                val slots = arrayOfNulls<JsonElement>(entries.size)
                for ((key, value) in entries) {
                    val index = key.toint()
                    slots[index - 1] = encodeValue(value, "$path[$index]", depth + 1, budget, images)
                }
                val result = JsonArray()
                for (slot in slots) result.add(slot ?: throw LuaError("$path: non-contiguous numeric keys"))
                return result
            }

            val result = JsonObject()
            for ((key, value) in entries) {
                if (key.type() != LuaValue.TSTRING) {
                    throw LuaError("$path: table key ${key.typename()} is not a string; arrays must be contiguous 1..n")
                }
                val name = key.tojstring()
                if (name == "\$image") throw LuaError("$path: '\$image' is a reserved key")
                countText(name, "$path.$name", budget)
                result.add(name, encodeValue(value, "$path.$name", depth + 1, budget, images))
            }
            return result
        } finally {
            budget.active.remove(table)
        }
    }

    private fun image(
        value: LuaValue,
        path: String,
        budget: Budget,
        images: MutableList<WireImage>?,
    ): JsonElement {
        if (images == null) throw LuaError("$path: image artifacts are not allowed here")
        val image = value.touserdata() as? WireImage
            ?: throw LuaError("$path: ${value.typename()} cannot cross an authority boundary")
        if (images.size >= MAX_IMAGES) throw LuaError("$path: more than $MAX_IMAGES images")
        if (image.bytes.size > MAX_IMAGE) throw LuaError("$path: image is larger than $MAX_IMAGE bytes")
        budget.imageBytes += image.bytes.size
        if (budget.imageBytes > MAX_TOTAL_IMAGE) {
            throw LuaError("$path: images are larger than $MAX_TOTAL_IMAGE bytes")
        }
        images.add(image)
        val reference = JsonObject()
        reference.addProperty("\$image", images.size)
        return reference
    }

    private fun countText(text: String, path: String, budget: Budget) {
        budget.stringBytes += utf8Bytes(text)
        if (budget.stringBytes > MAX_RESULT_BYTES) {
            throw LuaError("$path: text is larger than $MAX_RESULT_BYTES bytes")
        }
    }

    private fun utf8Bytes(text: String): Long {
        var bytes = 0L
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char.code < 0x80 -> bytes += 1
                char.code < 0x800 -> bytes += 2
                Character.isHighSurrogate(char) &&
                    index + 1 < text.length &&
                    Character.isLowSurrogate(text[index + 1]) -> {
                    bytes += 4
                    index++
                }
                else -> bytes += 3
            }
            index++
        }
        return bytes
    }

    // ── wire → Lua ─────────────────────────────────────────────────────

    private fun decodeValue(
        element: JsonElement,
        path: String,
        depth: Int,
        budget: Budget,
        images: List<ByteArray>?,
    ): LuaValue {
        if (depth > MAX_DEPTH) throw LuaError("$path: nested deeper than $MAX_DEPTH levels")
        if (++budget.nodes > MAX_NODES) throw LuaError("$path: more than $MAX_NODES values")
        if (element.isJsonNull) return LuaValue.NIL
        if (element.isJsonPrimitive) return primitive(element.asJsonPrimitive, path, budget)
        if (element.isJsonArray) {
            val array = element.asJsonArray
            if (array.size() > MAX_ARRAY) throw LuaError("$path: more than $MAX_ARRAY array entries")
            val table = LuaTable()
            for (index in 0 until array.size()) {
                table.rawset(index + 1, decodeValue(array.get(index), "$path[${index + 1}]", depth + 1, budget, images))
            }
            return table
        }

        val obj = element.asJsonObject
        if (obj.has("\$image")) {
            if (obj.size() != 1) throw LuaError("$path: '\$image' is a reserved key")
            if (images == null) throw LuaError("$path: image placeholders are only allowed in results")
            val reference = obj.get("\$image")
            if (reference == null || !reference.isJsonPrimitive || !reference.asJsonPrimitive.isNumber) {
                throw LuaError("$path: malformed image reference")
            }
            val index = try {
                reference.asJsonPrimitive.asBigDecimal.intValueExact()
            } catch (_: ArithmeticException) {
                throw LuaError("$path: malformed image reference")
            } catch (_: NumberFormatException) {
                throw LuaError("$path: malformed image reference")
            }
            val bytes = images.getOrNull(index - 1)
                ?: throw LuaError("$path: image reference $index is outside the reply artifacts")
            return WireImage(bytes).toLua()
        }
        if (obj.size() > MAX_NODES) throw LuaError("$path: more than $MAX_NODES entries")
        val table = LuaTable()
        for ((key, value) in obj.entrySet()) {
            countText(key, "$path.$key", budget)
            table.rawset(key, decodeValue(value, "$path.$key", depth + 1, budget, images))
        }
        return table
    }

    private fun primitive(primitive: JsonPrimitive, path: String, budget: Budget): LuaValue = when {
        primitive.isBoolean -> LuaValue.valueOf(primitive.asBoolean)
        primitive.isNumber -> number(primitive, path)
        else -> {
            val text = primitive.asString
            countText(text, path, budget)
            LuaValue.valueOf(text)
        }
    }

    private fun number(primitive: JsonPrimitive, path: String): LuaValue {
        val literal = primitive.asString
        val real = literal.indexOf('.') >= 0 || literal.indexOf('e') >= 0 || literal.indexOf('E') >= 0
        if (real) {
            val number = primitive.asDouble
            if (!number.isFinite()) throw LuaError("$path: non-finite number")
            return LuaValue.valueOf(number)
        }
        val decimal = try {
            primitive.asBigDecimal
        } catch (_: NumberFormatException) {
            throw LuaError("$path: invalid number")
        }
        return try {
            toLuaValue(decimal.longValueExact())
        } catch (_: ArithmeticException) {
            val number = decimal.toDouble()
            if (!number.isFinite()) throw LuaError("$path: non-finite number")
            LuaValue.valueOf(number)
        }
    }
}
