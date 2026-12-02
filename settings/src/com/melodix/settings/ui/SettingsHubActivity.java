package com.melodix.settings.ui;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;

/** Paramètres: the settings home. Each category opens its own page; nothing is edited on this screen. */
public final class SettingsHubActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(new SettingsKit(new ActivityHost(this)));
    }

    /** The page content, shown in this activity or in the settings panel of the main screen. */
    static void build(SettingsKit kit) {
        LinearLayout body = kit.open("Paramètres", true);

        kit.section(body, "Personnaliser");
        kit.navRow(body, SettingsIcon.APPEARANCE, "Apparence", "Thème, couleur d'accent, surfaces, arrondis", AppearanceActivity.class);
        kit.navRow(body, SettingsIcon.INTERFACE, "Interface", "Navigation, mini-lecteur, animations", BehaviourActivity.class);

        kit.section(body, "Musique");
        kit.navRow(body, SettingsIcon.PLAYBACK, "Lecture", "Progression, commandes, veille", PlaybackSettingsActivity.class);
        kit.navRow(body, SettingsIcon.LIBRARY, "Bibliothèque", "Tri des listes et favoris", LibrarySettingsActivity.class);
        kit.navRow(body, SettingsIcon.NOTIFICATIONS, "Notifications", "Commandes et pochettes", NotificationsSettingsActivity.class);

        kit.section(body, "Compte");
        kit.navRow(body, SettingsIcon.ACCOUNT, "Compte Spotify", "Compte, déconnexion, cache, qualité audio", SpotifyAccountActivity.class);

        kit.section(body, "Système");
        kit.navRow(body, SettingsIcon.STORAGE, "Stockage et diagnostic", "Cache, informations, état des composants", SystemInfoActivity.class);

        kit.caption(body, "Chaque réglage est enregistré dès que vous le modifiez.");
    }
}
