package com.melodix.bridge;

import com.melodix.library.Json;
import com.melodix.library.Library;
import com.melodix.settings.events.EventCategory;
import com.melodix.settings.events.EventLog;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Pref;
import com.melodix.settings.prefs.Preferences;

import java.util.List;
import java.util.Map;

/**
 * Pure-Java core of the native <-> WebView bridge for the new modules.
 * Message: {"v":1,"id":<number>,"op":"<name>","data":{...}}. Reply: {"v":1,"id":..,"ok":true|false,...}.
 * Only the operations below exist; nothing here touches sign-in, session or playback.
 * JavascriptInterface methods run on a WebView background thread, so handle() is serialised.
 */
public final class BridgeRouter {
    public static final int MAX_MESSAGE_CHARS = 2 * 1024 * 1024;

    private final Library library;
    private final Preferences prefs;
    private final EventLog events;

    public BridgeRouter(Library library, Preferences prefs, EventLog events) {
        this.library = library;
        this.prefs = prefs;
        this.events = events;
    }

    /** Never throws: every failure becomes an error reply. */
    public synchronized String handle(String message) {
        long id = -1;
        try {
            if (message == null || message.isEmpty()) return error(id, "empty");
            if (message.length() > MAX_MESSAGE_CHARS) return error(id, "too-large");
            Object root;
            try { root = Json.parse(message); } catch (IllegalArgumentException ex) { return error(id, "bad-json"); }
            if (!(root instanceof Map)) return error(id, "not-an-object");
            Map<?, ?> m = (Map<?, ?>) root;
            Object idv = m.get("id");
            if (idv instanceof Double) id = ((Double) idv).longValue();
            if (!Double.valueOf(1).equals(m.get("v"))) return error(id, "bad-version");
            Object op = m.get("op");
            Object data = m.get("data");
            if (!(op instanceof String)) return error(id, "no-op");
            if (data != null && !(data instanceof Map)) return error(id, "bad-data");
            Map<?, ?> d = data == null ? java.util.Collections.emptyMap() : (Map<?, ?>) data;
            return route(id, (String) op, d);
        } catch (RuntimeException ex) {
            return error(id, "internal");
        }
    }

    private String route(long id, String op, Map<?, ?> d) {
        if (op.equals("library.playlist")) {
            String uri = text(d.get("uri"));
            if (!uri.matches("spotify:(playlist|album|collection):[A-Za-z0-9:]+")) return error(id, "bad-uri");
            Object rows = d.get("rows");
            if (!(rows instanceof String)) return error(id, "bad-rows");
            Library.LoadResult r = library.loadPlaylistCache(uri, text(d.get("name")), (String) rows);
            if (r.error != null) return error(id, "unreadable-rows");
            return ok(id, "\"added\":" + r.added + ",\"skipped\":" + r.skipped);
        }
        if (op.equals("library.liked")) {
            Object raw = d.get("ids");
            if (!(raw instanceof String)) return error(id, "bad-ids");
            Library.LoadResult r = library.loadLikedCache((String) raw);
            if (r.error != null) return error(id, "unreadable-ids");
            return ok(id, "\"added\":" + r.added + ",\"skipped\":" + r.skipped);
        }
        if (op.equals("library.count")) {
            return ok(id, "\"tracks\":" + library.tracks().size() + ",\"playlists\":" + library.playlists().size());
        }
        if (op.equals("prefs.appearance")) {
            // Read only: the page can follow the user's appearance choices but never change them.
            StringBuilder b = new StringBuilder("\"values\":{");
            boolean first = true;
            for (Pref<?> p : Appearance.ALL) {
                if (!first) b.append(',');
                first = false;
                b.append(JsonOut.str(p.id)).append(':').append(JsonOut.str(String.valueOf(prefs.get(p))));
            }
            return ok(id, b.append('}').toString());
        }
        if (op.equals("events.add")) {
            EventCategory c = EventCategory.fromCode(text(d.get("category")));
            // The page may report what it saw; it may not flag confirmations or settings changes for the user.
            if (c == null || c == EventCategory.CONFIRMATION || c == EventCategory.SETTINGS) return error(id, "bad-category");
            String msg = text(d.get("message"));
            if (msg.isEmpty() || msg.length() > 300) return error(id, "bad-message");
            events.add(c, msg, false, text(d.get("key")));
            return ok(id, events.lastSaveFailed() ? "\"saved\":false" : "\"saved\":true");
        }
        if (op.equals("events.recent")) {
            List<com.melodix.settings.events.Event> list = events.list();
            StringBuilder b = new StringBuilder("\"events\":[");
            for (int i = 0; i < list.size() && i < 20; i++) {
                com.melodix.settings.events.Event e = list.get(i);
                if (i > 0) b.append(',');
                b.append("{\"category\":").append(JsonOut.str(e.category.code)).append(",\"message\":").append(JsonOut.str(e.message))
                 .append(",\"count\":").append(e.count).append(",\"time\":").append(e.timeMs).append('}');
            }
            return ok(id, b.append(']').toString());
        }
        return error(id, "unknown-op");
    }

    /** The JavaScript to pass to evaluateJavascript so the page receives a reply; callback name is fixed, not page-chosen. */
    public static String replyScript(String reply) {
        return "window.__melodixBridgeReply&&window.__melodixBridgeReply(" + JsonOut.str(reply) + ");";
    }

    private static String ok(long id, String fields) {
        return "{\"v\":1,\"id\":" + id + ",\"ok\":true" + (fields.isEmpty() ? "" : "," + fields) + "}";
    }

    private static String error(long id, String code) {
        return "{\"v\":1,\"id\":" + id + ",\"ok\":false,\"error\":" + JsonOut.str(code) + "}";
    }

    private static String text(Object o) { return o instanceof String ? (String) o : ""; }
}
