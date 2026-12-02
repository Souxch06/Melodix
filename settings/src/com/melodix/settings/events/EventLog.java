package com.melodix.settings.events;

import com.melodix.settings.prefs.PrefStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Notification centre and history. Business logic only: the native screen renders list().
 * Persists through the existing PrefStore (one key), so no second storage system.
 * A storage failure never loses the in-memory history; lastSaveFailed() reports it.
 */
public final class EventLog {
    public interface Clock { long now(); }

    public static final String KEY = "events.log.v1";
    public static final int CAPACITY = 200;
    public static final long DEDUPE_WINDOW_MS = 10000;

    private final PrefStore store;
    private final Clock clock;
    private final List<Event> events = new ArrayList<Event>(); // oldest first
    private long nextId = 1;
    private boolean lastSaveFailed;
    private int skippedOnLoad;

    public EventLog(PrefStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
        load();
    }

    /** Adds an event, or merges it into the last one with the same key inside the window. */
    public Event add(EventCategory category, String message, boolean important, String dedupeKey) {
        if (category == null) category = EventCategory.INFO;
        long now = clock.now();
        String key = dedupeKey == null ? "" : dedupeKey;
        if (!key.isEmpty()) {
            for (int i = events.size() - 1; i >= 0; i--) {
                Event e = events.get(i);
                if (now - e.timeMs > DEDUPE_WINDOW_MS) break;
                if (key.equals(e.dedupeKey) && e.category == category) {
                    Event merged = e.repeated(now);
                    events.remove(i);
                    events.add(merged);
                    save();
                    return merged;
                }
            }
        }
        Event e = new Event(nextId++, now, category, message, important, key, 1);
        events.add(e);
        trim();
        save();
        return e;
    }

    /** Newest first. */
    public List<Event> list() {
        List<Event> out = new ArrayList<Event>(events);
        Collections.reverse(out);
        return out;
    }

    /** Newest first, one category. */
    public List<Event> list(EventCategory category) {
        List<Event> out = new ArrayList<Event>();
        for (int i = events.size() - 1; i >= 0; i--) if (events.get(i).category == category) out.add(events.get(i));
        return out;
    }

    /** Clears the history; important events stay unless includeImportant. */
    public void clear(boolean includeImportant) {
        if (includeImportant) events.clear();
        else for (int i = events.size() - 1; i >= 0; i--) if (!events.get(i).important) events.remove(i);
        save();
    }

    public boolean lastSaveFailed() { return lastSaveFailed; }

    /** Stored lines that could not be read on load (corrupted or from an unknown format). */
    public int skippedOnLoad() { return skippedOnLoad; }

    // Drop the oldest ordinary events first; important ones go only if they alone exceed the capacity.
    private void trim() {
        for (int i = 0; events.size() > CAPACITY && i < events.size(); ) {
            if (!events.get(i).important) events.remove(i); else i++;
        }
        while (events.size() > CAPACITY) events.remove(0);
    }

    private void save() {
        StringBuilder sb = new StringBuilder();
        for (Event e : events) {
            sb.append(e.id).append('\t').append(e.timeMs).append('\t').append(e.category.code).append('\t')
              .append(e.important ? '1' : '0').append('\t').append(e.count).append('\t')
              .append(escape(e.dedupeKey)).append('\t').append(escape(e.message)).append('\n');
        }
        try {
            store.writeRaw(KEY, sb.toString());
            lastSaveFailed = false;
        } catch (RuntimeException ex) {
            lastSaveFailed = true;
        }
    }

    private void load() {
        String raw;
        try { raw = store.readRaw(KEY); } catch (RuntimeException ex) { raw = null; skippedOnLoad = -1; }
        if (raw == null || raw.isEmpty()) return;
        for (String line : raw.split("\n", -1)) {
            if (line.isEmpty()) continue;
            Event e = parse(line);
            if (e == null) { skippedOnLoad++; continue; }
            events.add(e);
            if (e.id >= nextId) nextId = e.id + 1;
        }
    }

    static Event parse(String line) {
        String[] f = line.split("\t", -1);
        if (f.length != 7) return null;
        try {
            EventCategory c = EventCategory.fromCode(f[2]);
            if (c == null) return null;
            if (!"0".equals(f[3]) && !"1".equals(f[3])) return null;
            return new Event(Long.parseLong(f[0]), Long.parseLong(f[1]), c, unescape(f[6]), "1".equals(f[3]), unescape(f[5]), Integer.parseInt(f[4]));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n");
    }

    static String unescape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(n == 't' ? '\t' : n == 'n' ? '\n' : n);
            } else sb.append(c);
        }
        return sb.toString();
    }
}
