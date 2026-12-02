package com.melodix.settings.prefs;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Finds settings by label or keyword. Matching ignores case and accents, so "theme" finds "Thème".
 * Pure Java: the Android screen only renders the results.
 */
public final class SettingsSearch {
    public static final class Entry {
        public final String prefId;
        public final String label;
        public final String category;
        public final String keywords;

        public Entry(String prefId, String label, String category, String keywords) {
            this.prefId = prefId; this.label = label; this.category = category; this.keywords = keywords;
        }
    }

    private static final List<Entry> CATALOG = Collections.unmodifiableList(java.util.Arrays.asList(
            new Entry(Appearance.THEME.id, "Thème", "Apparence", "clair sombre automatique couleur mode nuit"),
            new Entry(Appearance.ACCENT.id, "Couleur d'accent", "Apparence", "couleur hex rouge bleu palette personnaliser"),
            new Entry(Appearance.GLASS_INTENSITY.id, "Intensité Glass", "Apparence", "flou verre transparence effet glass"),
            new Entry(Appearance.PANEL_OPACITY.id, "Opacité des panneaux", "Apparence", "transparence fond panneau lisibilité"),
            new Entry(Appearance.REDUCE_MOTION.id, "Réduire les animations", "Apparence", "animation mouvement accessibilité transition"),
            new Entry(Appearance.ACCENT_NAV.id, "Accent sur la navigation", "Apparence", "onglet actif couleur accent navigation"),
            new Entry(Appearance.ACCENT_PROGRESS.id, "Accent sur la progression", "Apparence", "barre progression mini-lecteur couleur accent"),
            new Entry(Appearance.SURFACE.id, "Surfaces", "Apparence", "mat contour style habillage panneau carte fond")
    ));

    private SettingsSearch() { }

    /** Entries whose label or keywords contain every word of the query. Empty query returns nothing. */
    public static List<Entry> search(String query) {
        List<Entry> out = new ArrayList<Entry>();
        String q = fold(query).trim();
        if (q.isEmpty()) return out;
        String[] words = q.split("\\s+");
        for (Entry e : CATALOG) {
            String hay = fold(e.label + " " + e.category + " " + e.keywords);
            boolean all = true;
            for (String w : words) if (!hay.contains(w)) { all = false; break; }
            if (all) out.add(e);
        }
        return out;
    }

    public static List<Entry> all() {
        return CATALOG;
    }

    /** Lower-case, accents removed. */
    static String fold(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT);
    }
}
