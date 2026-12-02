package com.melodix.settings.ui;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The settings icons, drawn with real graphics (Robolectric native mode) through an ImageView, the way the screen shows them.
 * The first version of the main screen showed empty circles: an ImageView draws nothing for a drawable that reports no size.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class SettingsIconsTest {
    /** One row title per icon, in the order of the kinds. */
    private static final String[] TITLE_OF_KIND = {
            "Apparence", "Interface", "Lecture", "Bibliothèque", "Notifications", "Stockage et diagnostic", null, null,
            "Compte Spotify connecté", "Se déconnecter de Spotify", "Minuteur de veille", "Lecture aléatoire", "Répétition",
            "Actualiser la bibliothèque", "Rechercher sur Spotify", "Titres likés en premier", "Visuels Canvas", "Autorisations",
            "Historique des événements", "Réglages Melodix", "État de la connexion Spotify", "Quelque chose d'inconnu"};

    @Test public void everyRowTitleOfTheMainScreenGetsTheIconThatFitsIt() {
        for (int kind = 0; kind < TITLE_OF_KIND.length; kind++) {
            if (TITLE_OF_KIND[kind] == null) continue;   // back and chevron are not row icons
            assertEquals("icon for '" + TITLE_OF_KIND[kind] + "'", kind, SettingsIcons.kindFor(TITLE_OF_KIND[kind]));
        }
        assertEquals(SettingsIcons.COUNT, TITLE_OF_KIND.length);
    }

    @Test public void moreTitlesOfTheMainScreen() {
        Map<String, Integer> expected = new HashMap<String, Integer>();
        expected.put("Vider le cache de l'application", SettingsIcons.STORAGE);
        expected.put("Synchroniser la bibliothèque Spotify", SettingsIcons.SYNC);
        expected.put("Compte Spotify en ligne", SettingsIcons.ACCOUNT);
        expected.put("Thème actuel", SettingsIcons.APPEARANCE);
        expected.put("Couleur d'accent", SettingsIcons.APPEARANCE);
        expected.put("Notifications de Melodix", SettingsIcons.NOTIFICATIONS);
        expected.put("Lecture automatique après un titre", SettingsIcons.PLAYBACK);
        expected.put("Maintenir l'audio en arrière-plan", SettingsIcons.PLAYBACK);
        expected.put("Tous les réglages Melodix", SettingsIcons.SLIDERS);
        expected.put("Diagnostic interne", SettingsIcons.PULSE);
        expected.put("Affichage de la pochette dans la notification", SettingsIcons.IMAGE);
        expected.put("Flou derrière les panneaux", SettingsIcons.INTERFACE);
        expected.put("Ordre des listes", SettingsIcons.INFO);
        for (Map.Entry<String, Integer> e : expected.entrySet()) {
            assertEquals("icon for '" + e.getKey() + "'", (int) e.getValue(), SettingsIcons.kindFor(e.getKey()));
        }
        assertEquals("a null title is safe", SettingsIcons.INFO, SettingsIcons.kindFor(null));
        assertEquals("accents and case do not matter", SettingsIcons.LOGOUT, SettingsIcons.kindFor("DÉCONNEXION"));
    }

    @Test public void everyIconIsDrawnThroughAnImageViewAndIsNotClipped() {
        Activity a = Robolectric.buildActivity(Activity.class).setup().get();
        float d = a.getResources().getDisplayMetrics().density;
        int size = Math.round(40 * d), pad = Math.round(10 * d);
        Set<String> shapes = new HashSet<String>();
        for (int kind = 0; kind < TITLE_OF_KIND.length; kind++) {
            if (TITLE_OF_KIND[kind] == null) continue;
            Drawable icon = SettingsIcons.forLabel(a, TITLE_OF_KIND[kind], 0xfffafafa);
            assertNotNull(icon);
            assertTrue("'" + TITLE_OF_KIND[kind] + "' reports a size (an ImageView draws nothing otherwise)",
                    icon.getIntrinsicWidth() > 0 && icon.getIntrinsicHeight() > 0);
            ImageView view = new ImageView(a);
            view.setImageDrawable(icon);
            view.setPadding(pad, pad, pad, pad);
            view.measure(View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY));
            view.layout(0, 0, size, size);
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            view.draw(new Canvas(bmp));

            int drawn = 0, outside = 0;
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    boolean on = (bmp.getPixel(x, y) >>> 24) != 0;
                    if (on) drawn++;
                    // Anything beyond the 20 dp icon area (the box minus its padding, with a 2 px antialiasing margin).
                    if (on && (x < pad - 2 || y < pad - 2 || x >= size - pad + 2 || y >= size - pad + 2)) outside++;
                }
            }
            double share = 100.0 * drawn / (size * size);
            if (System.getProperty("melodix.icons.art") != null) System.out.println(art(bmp, size, TITLE_OF_KIND[kind]));
            assertTrue(String.format("'%s' is visible (%.1f%% of the box)", TITLE_OF_KIND[kind], share), share >= 1.5);
            assertTrue(String.format("'%s' is a line icon, not a blob (%.1f%% of the box)", TITLE_OF_KIND[kind], share), share <= 30);
            assertEquals("'" + TITLE_OF_KIND[kind] + "' stays inside its 20 dp area (pixels outside it)", 0, outside);

            int[] pixels = new int[size * size];
            bmp.getPixels(pixels, 0, size, 0, 0, size, size);
            assertTrue("'" + TITLE_OF_KIND[kind] + "' looks like another icon", shapes.add(Arrays.hashCode(pixels) + ":" + drawn));
        }
        assertFalse(shapes.isEmpty());
    }

    private static String art(Bitmap bmp, int size, String title) {
        StringBuilder b = new StringBuilder("ART " + title + "\n");
        for (int y = 0; y < size; y += 4) {
            for (int x = 0; x < size; x += 2) b.append((bmp.getPixel(x, y) >>> 24) != 0 ? '#' : '.');
            b.append('\n');
        }
        return b.toString();
    }
}
