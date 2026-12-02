package com.melodix.settings.ui;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;

import com.melodix.settings.prefs.Behaviour;

/** Bibliothèque: order of the lists and the liked-songs pin. The browsing screen itself is LibraryActivity. */
public final class LibrarySettingsActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(new SettingsKit(new ActivityHost(this)));
    }

    /** The page content, shown in this activity or in the settings panel of the main screen. */
    static void build(SettingsKit kit) {
        LinearLayout body = kit.open("Bibliothèque", true);

        kit.section(body, "Tri");
        kit.choiceRow(body, "Ordre des listes", "Playlists, albums, artistes et podcasts",
                Behaviour.LIB_SORT, new String[]{"default", "az", "za"}, new String[]{"Ordre d'origine", "A → Z", "Z → A"});

        kit.section(body, "Favoris");
        kit.switchRow(body, "Titres likés en premier", "Garde « Titres likés » en tête avec un tri alphabétique", Behaviour.LIB_PIN_LIKED);

        kit.section(body, "Organisation");
        kit.pendingRow(body, "Organisation des collections");
        kit.pendingRow(body, "Préférences d'affichage des listes");
    }
}
