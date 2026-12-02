package com.melodix.settings.events;

/** Stable codes: they are persisted, never rename one. */
public enum EventCategory {
    INFO("info"), CONFIRMATION("confirm"), WARNING("warn"), ERROR("error"),
    LIBRARY("library"), PLAYLIST("playlist"), SETTINGS("settings");

    public final String code;

    EventCategory(String code) { this.code = code; }

    /** Null for an unknown code (corrupted or future data). */
    public static EventCategory fromCode(String code) {
        for (EventCategory c : values()) if (c.code.equals(code)) return c;
        return null;
    }
}
