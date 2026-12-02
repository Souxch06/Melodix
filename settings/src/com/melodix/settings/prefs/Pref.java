package com.melodix.settings.prefs;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * One Melodix preference: stable id, type, default, and validation.
 * Ids are persisted; never rename one without adding a migration.
 */
public final class Pref<T> {
    public enum Type { BOOL, INT, ENUM, COLOR }

    private static final Pattern HEX = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    public final String id;
    public final Type type;
    public final T defaultValue;
    public final int min, max;            // INT bounds
    public final List<String> choices;    // ENUM values

    private Pref(String id, Type type, T defaultValue, int min, int max, List<String> choices) {
        this.id = id; this.type = type; this.defaultValue = defaultValue;
        this.min = min; this.max = max; this.choices = choices;
    }

    public static Pref<Boolean> bool(String id, boolean def) {
        return new Pref<Boolean>(id, Type.BOOL, def, 0, 0, Collections.<String>emptyList());
    }

    public static Pref<Integer> integer(String id, int def, int min, int max) {
        return new Pref<Integer>(id, Type.INT, def, min, max, Collections.<String>emptyList());
    }

    public static Pref<String> choice(String id, String def, String... values) {
        return new Pref<String>(id, Type.ENUM, def, 0, 0, Arrays.asList(values));
    }

    public static Pref<String> color(String id, String def) {
        return new Pref<String>(id, Type.COLOR, def, 0, 0, Collections.<String>emptyList());
    }

    /** Returns the value if valid, otherwise null (caller then keeps the default). */
    @SuppressWarnings("unchecked")
    public T parse(String raw) {
        if (raw == null) return null;
        switch (type) {
            case BOOL:
                if ("true".equals(raw)) return (T) Boolean.TRUE;
                if ("false".equals(raw)) return (T) Boolean.FALSE;
                return null;
            case INT:
                try {
                    int v = Integer.parseInt(raw);
                    return v >= min && v <= max ? (T) Integer.valueOf(v) : null;
                } catch (NumberFormatException e) { return null; }
            case ENUM:
                return choices.contains(raw) ? (T) raw : null;
            case COLOR:
                return HEX.matcher(raw).matches() ? (T) raw.toUpperCase() : null;
            default:
                return null;
        }
    }

    public String format(T value) {
        return String.valueOf(value);
    }
}
