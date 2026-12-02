package com.melodix.settings.ui;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Behaviour;

/** Apparence: theme, accent colour, surfaces, corners, live preview and Glass settings. Changes apply at once. */
public final class AppearanceActivity extends Activity {
    /** Accent presets: a neutral first, then a few colours. The field below accepts any other #RRGGBB. */
    static final String[] ACCENTS = {"#D4D4D8", "#60A5FA", "#4C63D2", "#A78BFA", "#F472B6", "#F87171", "#4ADE80", "#FB923C"};
    static final String[] ACCENT_NAMES = {"Gris clair", "Bleu", "Bleu nuit", "Violet", "Rose", "Rouge", "Vert", "Orange"};

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(new SettingsKit(new ActivityHost(this)));
    }

    /** The page content, shown in this activity or in the settings panel of the main screen. */
    static void build(SettingsKit kit) {
        kit.reapplyOnChange();
        LinearLayout body = kit.open("Apparence", true);

        kit.section(body, "Aperçu");
        preview(body, kit);

        kit.section(body, "Thème");
        kit.choiceRow(body, "Thème", "Automatique suit le réglage d'Android",
                Appearance.THEME, new String[]{"system", "light", "dark"}, new String[]{"Automatique", "Clair", "Sombre"});

        kit.section(body, "Couleur d'accent");
        kit.accentRow(body, Appearance.ACCENT, ACCENTS, ACCENT_NAMES);
        customAccent(body, kit);
        kit.switchRow(body, "Accent sur la navigation", "Colore l'onglet actif", Appearance.ACCENT_NAV);
        kit.switchRow(body, "Accent sur la progression", "Colore la barre du mini-lecteur", Appearance.ACCENT_PROGRESS);

        kit.section(body, "Style des surfaces");
        kit.choiceRow(body, "Surfaces", "Verre, mat ou contour",
                Appearance.SURFACE, new String[]{"glass", "matte", "outline"}, new String[]{"Verre", "Mat", "Contour"});

        kit.section(body, "Arrondis");
        kit.choiceRow(body, "Arrondis", "Compact, standard ou arrondi",
                Behaviour.CORNERS, new String[]{"compact", "standard", "round"}, new String[]{"Compact", "Standard", "Arrondi"});

        kit.section(body, "Réglages visuels");
        kit.sliderRow(body, "Intensité du Glass", "Teinte de l'accent dans les surfaces", Appearance.GLASS_INTENSITY);
        kit.sliderRow(body, "Opacité des panneaux", "Plus bas, plus le fond transparaît", Appearance.PANEL_OPACITY);

        kit.section(body, "Réinitialiser");
        kit.actionRow(body, "Réinitialiser l'apparence", "Revient au thème, à la couleur et aux surfaces par défaut", new View.OnClickListener() {
            @Override public void onClick(View v) { kit.resetAppearance(); }
        });
    }

    /** A small copy of a glass panel, the navigation and the progress bar, drawn with the saved values. */
    private static void preview(LinearLayout body, SettingsKit kit) {
        GlassStyle s = kit.style();
        LinearLayout card = new LinearLayout(kit.context());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(kit.dp(16), kit.dp(14), kit.dp(16), kit.dp(14));
        card.setBackground(s.panelDrawable(kit.dp(18)));
        card.addView(kit.text("Titre en cours", 16, s.text));
        card.addView(kit.text("Artiste · Album", 13, s.subtext));

        LinearLayout track = new LinearLayout(kit.context());
        track.setOrientation(LinearLayout.HORIZONTAL);
        View done = new View(kit.context());
        GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(kit.dp(2));
        fill.setColor(s.accent);
        done.setBackground(fill);
        View rest = new View(kit.context());
        rest.setBackgroundColor(s.dark ? 0x26ffffff : 0x1f000000);
        track.addView(done, new LinearLayout.LayoutParams(0, kit.dp(3), 0.6f));
        track.addView(rest, new LinearLayout.LayoutParams(0, kit.dp(3), 0.4f));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = kit.dp(12);
        card.addView(track, tp);

        LinearLayout nav = new LinearLayout(kit.context());
        nav.setPadding(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6));
        nav.setBackground(s.panelDrawable(kit.dp(22)));
        String[] names = {"Accueil", "Recherche", "Bibliothèque"};
        for (int i = 0; i < names.length; i++) {
            TextView tab = kit.text(names[i], 12, i == 0 ? s.text : s.subtext);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, kit.dp(8), 0, kit.dp(8));
            if (i == 0) {
                GradientDrawable pill = new GradientDrawable();
                pill.setCornerRadius(kit.dp(16));
                pill.setColor((s.accent & 0x00ffffff) | 0x40000000);
                tab.setBackground(pill);
            }
            nav.addView(tab, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = kit.dp(12);
        card.addView(nav, np);

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.bottomMargin = kit.dp(8);
        body.addView(card, cp);
    }

    /** Any other colour, typed as #RRGGBB. Invalid input is refused with a message and nothing is saved. */
    private static void customAccent(LinearLayout body, final SettingsKit kit) {
        GlassStyle style = kit.style();
        LinearLayout box = new LinearLayout(kit.context());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(kit.dp(4), kit.dp(8), kit.dp(4), kit.dp(12));
        box.addView(kit.text("Couleur personnalisée", 16, style.text));
        TextView hint = kit.text("Au format #RRGGBB", 13, style.subtext);
        hint.setPadding(0, kit.dp(2), 0, kit.dp(8));
        box.addView(hint);

        LinearLayout line = new LinearLayout(kit.context());
        line.setGravity(Gravity.CENTER_VERTICAL);
        final EditText field = new EditText(kit.context());
        field.setSingleLine(true);
        field.setMinimumHeight(kit.dp(48));   // a touch target is at least 48 dp
        field.setHint("#RRGGBB");
        field.setText(kit.prefs().get(Appearance.ACCENT));
        field.setTextSize(15);
        field.setTextColor(style.text);
        field.setHintTextColor(style.subtext);
        field.setBackground(style.panelDrawable(kit.dp(12)));   // a rounded field in the style of the cards, not the system underline
        field.setPadding(kit.dp(14), 0, kit.dp(14), 0);
        field.setContentDescription("Couleur personnalisée au format hexadécimal");
        line.addView(field, new LinearLayout.LayoutParams(0, kit.dp(48), 1f));

        Button apply = new Button(kit.context());
        apply.setAllCaps(false);
        apply.setText("Appliquer");
        apply.setTextColor(style.text);
        apply.setTextSize(14);
        android.graphics.drawable.GradientDrawable fill = new android.graphics.drawable.GradientDrawable();
        fill.setCornerRadius(kit.dp(12));
        fill.setColor((0x33 << 24) | (style.accent & 0xffffff));
        apply.setBackground(fill);
        apply.setMinimumHeight(kit.dp(48));
        apply.setMinHeight(kit.dp(48));
        apply.setPadding(kit.dp(16), 0, kit.dp(16), 0);
        apply.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (kit.save(Appearance.ACCENT, field.getText().toString().trim())) {
                    kit.reload();
                } else {
                    Toast.makeText(kit.context(), "Couleur invalide : utilisez le format #RRGGBB", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-2, kit.dp(48));
        ap.leftMargin = kit.dp(12);
        line.addView(apply, ap);
        box.addView(line, new LinearLayout.LayoutParams(-1, -2));
        kit.addToCard(body, box);
    }

}
