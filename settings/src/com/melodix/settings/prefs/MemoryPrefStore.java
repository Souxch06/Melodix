package com.melodix.settings.prefs;

import java.util.HashMap;
import java.util.Map;

/** In-memory PrefStore for tests and for the non-persistent preview of values. */
public final class MemoryPrefStore implements PrefStore {
    private final Map<String, String> data = new HashMap<String, String>();

    @Override public String readRaw(String id) { return data.get(id); }
    @Override public void writeRaw(String id, String raw) { data.put(id, raw); }
    @Override public void remove(String id) { data.remove(id); }
}
