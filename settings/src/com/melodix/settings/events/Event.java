package com.melodix.settings.events;

/** One immutable entry of the notification history. */
public final class Event {
    public final long id;
    public final long timeMs;
    public final EventCategory category;
    public final String message;
    public final boolean important;
    /** Events with the same non-empty key close in time are merged; count says how many. */
    public final String dedupeKey;
    public final int count;

    public Event(long id, long timeMs, EventCategory category, String message, boolean important, String dedupeKey, int count) {
        this.id = id;
        this.timeMs = timeMs;
        this.category = category;
        this.message = message == null ? "" : message;
        this.important = important;
        this.dedupeKey = dedupeKey == null ? "" : dedupeKey;
        this.count = count < 1 ? 1 : count;
    }

    Event repeated(long when) {
        return new Event(id, when, category, message, important, dedupeKey, count + 1);
    }
}
