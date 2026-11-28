package ru.pyxiion.pxdev.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Bounded, connection-scoped chat retention. Cursors are {@code <session>:<epoch>:<count>}; a process-random
 * session and a per-join epoch make a cursor from another client, another launch or an older connection a gap.
 */
final class ChatLog {
    private static final int MAX_ENTRIES = 256;
    private static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_TEXT_CHARS = 4096;

    private final String session;
    private final List<Entry> entries = new ArrayList<>();
    private long epoch;
    private long nextSeq;
    private long firstRetained;
    private int bytes;

    ChatLog(String session) {
        this.session = session;
    }

    synchronized void begin(long newEpoch) {
        epoch = newEpoch;
        entries.clear();
        nextSeq = 0;
        firstRetained = 0;
        bytes = 0;
    }

    synchronized void add(String type, String text, String sender) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (text.length() > MAX_TEXT_CHARS) {
            text = text.substring(0, MAX_TEXT_CHARS) + "...";
        }
        String cleanSender = sender == null || sender.isEmpty() ? null : sender;
        Entry entry = new Entry(nextSeq++, type, text, cleanSender, System.currentTimeMillis());
        entries.add(entry);
        bytes += entry.sizeBytes();
        while (entries.size() > MAX_ENTRIES || bytes > MAX_BYTES) {
            Entry removed = entries.remove(0);
            bytes -= removed.sizeBytes();
        }
        firstRetained = entries.isEmpty() ? nextSeq : entries.get(0).seq;
    }

    synchronized JsonObject page(String after) {
        boolean everything = after == null;
        boolean gap = false;
        long from = 0;

        if (after != null) {
            int first = after.indexOf(':');
            int second = first < 0 ? -1 : after.indexOf(':', first + 1);
            if (first <= 0 || second <= first + 1 || second == after.length() - 1) {
                gap = true;
            } else {
                try {
                    String cursorSession = after.substring(0, first);
                    long cursorEpoch = Long.parseLong(after.substring(first + 1, second));
                    long cursorSeq = Long.parseLong(after.substring(second + 1));
                    if (!session.equals(cursorSession)
                            || cursorEpoch != epoch
                            || cursorSeq < firstRetained
                            || cursorSeq > nextSeq) {
                        gap = true;
                    } else {
                        from = cursorSeq;
                    }
                } catch (NumberFormatException ex) {
                    gap = true;
                }
            }
            if (gap) {
                everything = true;
            }
        }

        JsonArray messages = new JsonArray();
        for (Entry entry : entries) {
            if (everything || entry.seq >= from) {
                JsonObject message = new JsonObject();
                message.addProperty("cursor", session + ":" + epoch + ":" + entry.seq);
                message.addProperty("type", entry.type);
                message.addProperty("text", entry.text);
                if (entry.sender != null) {
                    message.addProperty("sender", entry.sender);
                }
                message.addProperty("time", entry.time);
                messages.add(message);
            }
        }

        JsonObject response = new JsonObject();
        response.add("messages", messages);
        response.addProperty("next_cursor", session + ":" + epoch + ":" + nextSeq);
        response.addProperty("gap", gap);
        return response;
    }

    private record Entry(long seq, String type, String text, String sender, long time) {
        int sizeBytes() {
            int size = text.getBytes(StandardCharsets.UTF_8).length;
            if (sender != null) {
                size += sender.getBytes(StandardCharsets.UTF_8).length;
            }
            return size;
        }
    }
}
