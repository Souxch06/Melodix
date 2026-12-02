package com.melodix.settings.ui;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;

import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Behaviour;

/** Interface: navigation, mini-player, animations and effects. Options with no backing feature are shown as unavailable. */
public final class BehaviourActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(new SettingsKit(new ActivityHost(this)));
    }

    /** The page content, shown in this activity or in the settings panel of the main screen. */
    static void build(SettingsKit kit) {
        LinearLayout body = kit.open("Interface", true);

        kit.section(body, "Navigation");
        kit.switchRow(body, "Libellés de la barre de navigation", "Affiche le nom sous chaque onglet", Behaviour.NAV_LABELS);

        kit.section(body, "Mini-lecteur");
        kit.switchRow(body, "Mini-lecteur compact", "Réduit la pochette et la hauteur du mini-lecteur", Behaviour.MINI_COMPACT);

        kit.section(body, "Animations et effets");
        kit.switchRow(body, "Réduire les animations", "Supprime les animations d'ouverture et de changement d'onglet", Appearance.REDUCE_MOTION);
        kit.switchRow(body, "Flou derrière les panneaux", "Floute la page sous un panneau (Android 12 et plus)", Behaviour.PANEL_BLUR);
        kit.pendingRow(body, "Transitions entre écrans");

        kit.section(body, "Affichage");
        kit.pendingRow(body, "Densité de l'interface");
        kit.pendingRow(body, "Affichage des pochettes");
    }
}
