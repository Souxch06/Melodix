package com.melodix.settings.ui;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;

import com.melodix.settings.prefs.Behaviour;

/** Lecture: the progress shown by the mini-player. Playback controls and the sleep timer are not built yet, so they are shown as unavailable. */
public final class PlaybackSettingsActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(new SettingsKit(new ActivityHost(this)));
    }

    /** The page content, shown in this activity or in the settings panel of the main screen. */
    static void build(SettingsKit kit) {
        LinearLayout body = kit.open("Lecture", true);

        kit.section(body, "Progression");
        kit.switchRow(body, "Progression du mini-lecteur", "Affiche la progression du titre sous le mini-lecteur", Behaviour.MINI_PROGRESS);

        kit.section(body, "Commandes");
        kit.pendingRow(body, "Comportement des boutons de lecture");
        kit.note(body, "La répétition et la lecture aléatoire se règlent depuis le lecteur.");

        kit.section(body, "Veille");
        kit.pendingRow(body, "Minuteur de veille");
    }
}
