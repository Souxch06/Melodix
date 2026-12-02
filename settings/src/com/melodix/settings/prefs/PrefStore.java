package com.melodix.settings.prefs;

/** Storage port. Android code implements it over SharedPreferences; tests use MemoryPrefStore. */
public interface PrefStore {
    /** Raw stored text for an id, or null when absent. */
    String readRaw(String id);

    /** Stores raw text. */
    void writeRaw(String id, String raw);

    /** Removes an id. */
    void remove(String id);
}
