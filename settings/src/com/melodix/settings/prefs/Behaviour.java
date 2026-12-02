package com.melodix.settings.prefs;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Interface and player-display settings. Each id is read by the shell through ThemeStore (same file, same keys). */
public final class Behaviour {
    public static final Pref<Boolean> NAV_LABELS = Pref.bool("ui.navLabels", true);
    public static final Pref<String> CORNERS = Pref.choice("ui.corners", "standard", "compact", "standard", "round");
    public static final Pref<Boolean> MINI_PROGRESS = Pref.bool("player.miniProgress", true);
    public static final Pref<Boolean> MINI_COMPACT = Pref.bool("player.miniCompact", false);
    public static final Pref<Boolean> PANEL_BLUR = Pref.bool("panels.blur", true);
    public static final Pref<String> LIB_SORT = Pref.choice("library.sort", "default", "default", "az", "za");
    public static final Pref<Boolean> LIB_PIN_LIKED = Pref.bool("library.pinLiked", true);

    public static final List<Pref<?>> ALL =
            Collections.unmodifiableList(Arrays.<Pref<?>>asList(NAV_LABELS, CORNERS, MINI_PROGRESS, MINI_COMPACT, PANEL_BLUR, LIB_SORT, LIB_PIN_LIKED));

    private Behaviour() { }
}
