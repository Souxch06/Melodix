package com.melodix.settings.prefs;

/** Plain-Java checks (no framework). Run by scripts/test_settings_prefs.sh. */
public final class PreferencesTest {
    private static int failures = 0;

    private static void check(boolean ok, String name) {
        if (!ok) { failures++; System.out.println("FAIL: " + name); }
        else System.out.println("ok: " + name);
    }

    private static Pref<?> findPref(String id) {
        for (Pref<?> p : Appearance.ALL) if (p.id.equals(id)) return p;
        return null;
    }

    public static void main(String[] args) {
        MemoryPrefStore store = new MemoryPrefStore();
        Preferences p = new Preferences(store);

        check(p.get(Appearance.THEME).equals("system"), "theme defaults to system");
        check(p.get(Appearance.GLASS_INTENSITY) == 60, "glass intensity defaults to 60");
        check(p.get(Appearance.REDUCE_MOTION) == false, "reduce motion defaults to false");

        check(p.set(Appearance.THEME, "dark"), "theme accepts dark");
        check(p.get(Appearance.THEME).equals("dark"), "theme reads back dark");
        check(!p.set(Appearance.THEME, "neon"), "theme rejects unknown choice");
        check(p.get(Appearance.THEME).equals("dark"), "rejected theme keeps previous value");

        check(p.set(Appearance.GLASS_INTENSITY, "100"), "intensity accepts upper bound");
        check(!p.set(Appearance.GLASS_INTENSITY, "101"), "intensity rejects above bound");
        check(!p.set(Appearance.GLASS_INTENSITY, "abc"), "intensity rejects text");
        check(p.get(Appearance.GLASS_INTENSITY) == 100, "intensity keeps last valid value");

        check(p.set(Appearance.ACCENT, "#a78bfa"), "accent accepts lowercase hex");
        check(p.get(Appearance.ACCENT).equals("#A78BFA"), "accent stored uppercase");
        check(!p.set(Appearance.ACCENT, "violet"), "accent rejects name");
        check(!p.set(Appearance.ACCENT, "#FFF"), "accent rejects short hex");

        check(p.set(Appearance.REDUCE_MOTION, "true"), "bool accepts true");
        check(!p.set(Appearance.REDUCE_MOTION, "yes"), "bool rejects yes");

        store.writeRaw(Appearance.GLASS_INTENSITY.id, "garbage");
        check(p.get(Appearance.GLASS_INTENSITY) == 60, "corrupt stored value falls back to default");

        p.resetAppearance();
        check(p.get(Appearance.THEME).equals("system"), "reset restores theme default");
        check(p.get(Appearance.ACCENT).equals("#D4D4D8"), "reset restores accent default (neutral grey, not violet)");
        check(!p.get(Appearance.ACCENT).equalsIgnoreCase("#A78BFA"), "default accent is no longer the old violet");

        // Restart: a new Preferences over the same store (what a relaunch does) reads back what was saved.
        MemoryPrefStore disk = new MemoryPrefStore();
        Preferences before = new Preferences(disk);
        before.set(Appearance.THEME, "light");
        before.set(Appearance.ACCENT, "#60a5fa");
        before.set(Appearance.GLASS_INTENSITY, "35");
        before.set(Appearance.PANEL_OPACITY, "55");
        before.set(Appearance.REDUCE_MOTION, "true");
        Preferences after = new Preferences(disk);   // "after the restart"
        after.migrate();
        check(after.get(Appearance.THEME).equals("light"), "theme survives a restart");
        check(after.get(Appearance.ACCENT).equals("#60A5FA"), "accent survives a restart");
        check(after.get(Appearance.GLASS_INTENSITY) == 35, "glass intensity survives a restart");
        check(after.get(Appearance.PANEL_OPACITY) == 55, "panel opacity survives a restart");
        check(after.get(Appearance.REDUCE_MOTION), "reduce motion survives a restart");
        after.resetAppearance();
        check(new Preferences(disk).get(Appearance.THEME).equals("system"), "reset is also persisted");

        p.migrate();
        check(String.valueOf(Preferences.SCHEMA_VERSION).equals(store.readRaw(Preferences.VERSION_KEY)), "migrate writes schema version");
        p.migrate();
        check(String.valueOf(Preferences.SCHEMA_VERSION).equals(store.readRaw(Preferences.VERSION_KEY)), "migrate is idempotent");

        check(Appearance.ALL.size() == 8, "appearance schema lists 8 prefs");
        java.util.Set<String> ids = new java.util.HashSet<String>();
        for (Pref<?> pref : Appearance.ALL) ids.add(pref.id);
        check(ids.size() == Appearance.ALL.size(), "pref ids are unique");

        // Search: accents and case ignored, every word must match, empty query finds nothing.
        check(SettingsSearch.search("theme").size() == 1 && SettingsSearch.search("theme").get(0).prefId.equals(Appearance.THEME.id), "search finds Thème without accent");
        check(SettingsSearch.search("THÈME").size() == 1, "search ignores case and accents in query");
        check(SettingsSearch.search("accent hex").size() == 1, "search requires every word");
        check(SettingsSearch.search("verre").size() == 1, "search matches keywords");
        check(SettingsSearch.search("animation").size() == 1, "search finds animations");
        check(SettingsSearch.search("").isEmpty(), "empty query returns nothing");
        check(SettingsSearch.search("zzzz").isEmpty(), "unknown word returns nothing");
        check(SettingsSearch.all().size() == Appearance.ALL.size(), "every appearance pref is searchable");
        for (SettingsSearch.Entry e : SettingsSearch.all()) {
            check(findPref(e.prefId) != null, "search entry points to a real pref: " + e.prefId);
        }

        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("settings prefs tests: all passed");
    }
}
