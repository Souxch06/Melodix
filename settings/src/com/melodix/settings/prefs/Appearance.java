package com.melodix.settings.prefs;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Appearance schema. Stable ids; defaults keep today's look. */
public final class Appearance {
    public static final Pref<String> THEME =
            Pref.choice("appearance.theme", "system", "system", "light", "dark");
    public static final Pref<String> ACCENT =
            Pref.color("appearance.accent", "#D4D4D8");
    public static final Pref<Integer> GLASS_INTENSITY =
            Pref.integer("appearance.glass.intensity", 60, 0, 100);
    public static final Pref<Integer> PANEL_OPACITY =
            Pref.integer("appearance.glass.panelOpacity", 70, 20, 100);
    public static final Pref<Boolean> REDUCE_MOTION =
            Pref.bool("appearance.reduceMotion", false);
    /** Couleur d'accent : coloriser l'onglet actif et la progression du mini-lecteur. */
    public static final Pref<Boolean> ACCENT_NAV =
            Pref.bool("appearance.accentNav", true);
    public static final Pref<Boolean> ACCENT_PROGRESS =
            Pref.bool("appearance.accentProgress", true);
    /** Surface look of panels, mini-player, navigation and cards: glass (default), matte (opaque), outline (no fill). */
    public static final Pref<String> SURFACE =
            Pref.choice("appearance.surface", "glass", "glass", "matte", "outline");

    public static final List<Pref<?>> ALL =
            Collections.unmodifiableList(Arrays.<Pref<?>>asList(THEME, ACCENT, GLASS_INTENSITY, PANEL_OPACITY, REDUCE_MOTION, SURFACE, ACCENT_NAV, ACCENT_PROGRESS));

    private Appearance() { }
}
