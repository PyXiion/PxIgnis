package ru.pyxiion.pxdev.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.world.phys.Vec3;

/** Strict readers for the flat request object: wrong types are rejected, never coerced silently. */
final class Wire {
    static String string(JsonObject object, String key) {
        String value = optionalString(object, key);
        if (value == null) {
            throw Reject.rejected("missing string field '" + key + "'");
        }
        return value;
    }

    static String optionalString(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonPrimitive()) {
            throw Reject.rejected("field '" + key + "' must be a string");
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isString()) {
            throw Reject.rejected("field '" + key + "' must be a string");
        }
        return primitive.getAsString();
    }

    static int integer(JsonObject object, String key) {
        Integer value = optionalInteger(object, key);
        if (value == null) {
            throw Reject.rejected("missing integer field '" + key + "'");
        }
        return value;
    }

    static Integer optionalInteger(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonPrimitive()) {
            throw Reject.rejected("field '" + key + "' must be an integer");
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber()) {
            throw Reject.rejected("field '" + key + "' must be an integer");
        }
        try {
            return primitive.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException ex) {
            throw Reject.rejected("field '" + key + "' must be an integer");
        }
    }

    static double number(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            throw Reject.rejected("missing number field '" + key + "'");
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber()) {
            throw Reject.rejected("field '" + key + "' must be a number");
        }
        try {
            return primitive.getAsBigDecimal().doubleValue();
        } catch (NumberFormatException ex) {
            throw Reject.rejected("field '" + key + "' must be a number");
        }
    }

    static boolean bool(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            throw Reject.rejected("missing boolean field '" + key + "'");
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isBoolean()) {
            throw Reject.rejected("field '" + key + "' must be a boolean");
        }
        return primitive.getAsBoolean();
    }

    /** A finite world-space point from a nested {x,y,z} object. */
    static Vec3 vector(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonObject()) {
            throw Reject.rejected("missing object field '" + key + "'");
        }
        JsonObject point = element.getAsJsonObject();
        double x = number(point, "x");
        double y = number(point, "y");
        double z = number(point, "z");
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw Reject.rejected("field '" + key + "' must contain finite coordinates");
        }
        return new Vec3(x, y, z);
    }

    private Wire() {}
}
