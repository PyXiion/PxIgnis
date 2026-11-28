package ru.pyxiion.pxdev.client;

import com.google.gson.JsonObject;

/** One wire reply: the JSON line followed by raw PNG bytes only when {@link #png} is non-null. */
final class Reply {
    final JsonObject json;
    final byte[] png;

    private Reply(JsonObject json, byte[] png) {
        this.json = json;
        this.png = png;
    }

    static Reply json(JsonObject json) {
        return new Reply(json, null);
    }

    static Reply png(JsonObject json, byte[] png) {
        return new Reply(json, png);
    }

    static Reply error(String status, String message) {
        JsonObject json = new JsonObject();
        json.addProperty("ok", false);
        if (status != null) {
            json.addProperty("status", status);
        }
        json.addProperty("error", message == null || message.isEmpty() ? "request failed" : message);
        return new Reply(json, null);
    }
}
