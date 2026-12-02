package com.melodix.settings.prefs;

/**
 * Central read/write access. A value that is missing or invalid reads as the default,
 * so a corrupted or future-version value never crashes the app.
 */
public final class Preferences {
    /** Bump when an id or meaning changes; add a step to migrate(). */
    public static final int SCHEMA_VERSION = 1;
    public static final String VERSION_KEY = "prefs.schemaVersion";

    private final PrefStore store;

    public Preferences(PrefStore store) {
        this.store = store;
    }

    public <T> T get(Pref<T> pref) {
        T value = pref.parse(store.readRaw(pref.id));
        return value != null ? value : pref.defaultValue;
    }

    /** Returns false (and stores nothing) when the value is not valid for the pref. */
    public <T> boolean set(Pref<T> pref, String raw) {
        T value = pref.parse(raw);
        if (value == null) return false;
        store.writeRaw(pref.id, pref.type == Pref.Type.COLOR ? raw.toUpperCase() : raw);
        return true;
    }

    public <T> void reset(Pref<T> pref) {
        store.remove(pref.id);
    }

    public void resetAppearance() {
        for (Pref<?> p : Appearance.ALL) store.remove(p.id);
    }

    /** Brings stored data to SCHEMA_VERSION. Safe to call on every start. */
    public void migrate() {
        String v = store.readRaw(VERSION_KEY);
        // Version 0 (no schema) needs no rewrite: values are read through defaults.
        int from = v == null ? 0 : parseVersion(v);
        if (from > SCHEMA_VERSION) return; // written by a newer build: leave it alone
        store.writeRaw(VERSION_KEY, String.valueOf(SCHEMA_VERSION));
    }

    private static int parseVersion(String v) {
        try { return Integer.parseInt(v); } catch (NumberFormatException e) { return 0; }
    }
}
