import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Preferences;
import com.melodix.settings.ui.AppearanceActivity;
import com.melodix.settings.ui.BehaviourActivity;
import com.melodix.settings.ui.LibrarySettingsActivity;
import com.melodix.settings.ui.NotificationsSettingsActivity;
import com.melodix.settings.ui.PlaybackSettingsActivity;
import com.melodix.settings.ui.SettingsHubActivity;
import com.melodix.settings.ui.SystemInfoActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Real layout measurement of every settings page (Robolectric runs the framework's own measure and layout). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class SettingsRenderTest {
    private static final int ICON_PX = 72; // 24 dp at xxhdpi (3x)

    @Test public void hubListsEveryCategoryOnScreen() {
        assertPageHas(SettingsHubActivity.class, "Paramètres",
                "PERSONNALISER", "Apparence", "Interface", "MUSIQUE", "Lecture", "Bibliothèque", "Notifications",
                "SYSTÈME", "Stockage et diagnostic");
    }

    @Test public void appearancePageHasItsControls() {
        assertPageHas(AppearanceActivity.class, "Apparence",
                "APERÇU", "Thème", "Couleur d'accent", "Surfaces", "Arrondis",
                "Intensité du Glass", "Opacité des panneaux", "Réinitialiser l'apparence");
    }

    @Test public void interfacePageHasItsControls() {
        assertPageHas(BehaviourActivity.class, "Interface",
                "Libellés de la barre de navigation", "Mini-lecteur compact", "Réduire les animations",
                "Flou derrière les panneaux", "Transitions entre écrans", "Densité de l'interface", "Affichage des pochettes");
    }

    @Test public void playbackPageHasItsControls() {
        assertPageHas(PlaybackSettingsActivity.class, "Lecture",
                "Progression du mini-lecteur", "Comportement des boutons de lecture", "Minuteur de veille");
    }

    @Test public void libraryPageHasItsControls() {
        assertPageHas(LibrarySettingsActivity.class, "Bibliothèque",
                "Ordre des listes", "Titres likés en premier", "Organisation des collections");
    }

    @Test public void notificationsPageHasItsControls() {
        assertPageHas(NotificationsSettingsActivity.class, "Notifications",
                "Autorisations de notification", "Affichage de la pochette dans la notification", "Commandes multimédias dans la notification");
    }

    @Test public void storagePageHasItsControls() {
        assertPageHas(SystemInfoActivity.class, "Stockage et diagnostic",
                "Cache temporaire", "Vider le cache", "Version", "Réglages Melodix", "Historique des événements");
    }

    @Test public void backControlFinishesEveryPage() {
        for (Class<? extends Activity> cls : pages()) {
            ActivityController<? extends Activity> c = Robolectric.buildActivity(cls).setup();
            View back = findByDescription(c.get().getWindow().getDecorView(), "Retour");
            assertNotNull(cls.getSimpleName() + " has no back control", back);
            back.performClick();
            assertTrue(cls.getSimpleName() + " back does not finish", c.get().isFinishing());
        }
    }

    @Test public void openingAPageKeepsSavedPreferences() {
        Preferences prefs = new Preferences(new AndroidPrefStore(Robolectric.setupActivity(Activity.class)));
        prefs.set(Appearance.THEME, "dark");
        Robolectric.buildActivity(AppearanceActivity.class).setup();
        assertEquals("dark", prefs.get(Appearance.THEME));
    }

    private static List<Class<? extends Activity>> pages() {
        List<Class<? extends Activity>> list = new ArrayList<>();
        list.add(SettingsHubActivity.class); list.add(AppearanceActivity.class); list.add(BehaviourActivity.class);
        list.add(PlaybackSettingsActivity.class); list.add(LibrarySettingsActivity.class);
        list.add(NotificationsSettingsActivity.class); list.add(SystemInfoActivity.class);
        return list;
    }

    private static <T extends Activity> void assertPageHas(Class<T> cls, String title, String... labels) {
        ActivityController<T> c = Robolectric.buildActivity(cls).setup();
        View decor = c.get().getWindow().getDecorView();
        if (System.getProperty("melodix.dump") != null) dump(decor, "", 0);
        assertNotNull(cls.getSimpleName() + " has no title", find(decor, title));
        for (String label : labels) {
            TextView t = find(decor, label);
            assertNotNull(cls.getSimpleName() + " is missing '" + label + "'", t);
            assertTrue(cls.getSimpleName() + " '" + label + "' has no size: " + t.getWidth() + "x" + t.getHeight(),
                    t.getWidth() > 0 && t.getHeight() > 0);
        }
        int[] bad = new int[1];
        checkIcons(decor, bad);
        assertEquals(cls.getSimpleName() + " has an icon with a wrong size", 0, bad[0]);
    }

    private static void checkIcons(View v, int[] bad) {
        if (v.getClass().getSimpleName().equals("SettingsIcon") && (v.getWidth() != ICON_PX || v.getHeight() != ICON_PX)) bad[0]++;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) checkIcons(g.getChildAt(i), bad);
        }
    }

    static TextView find(View v, String text) {
        if (v instanceof TextView && text.equals(String.valueOf(((TextView) v).getText()))) return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView t = find(g.getChildAt(i), text);
                if (t != null) return t;
            }
        }
        return null;
    }

    static View findByDescription(View v, String description) {
        if (description.equals(String.valueOf(v.getContentDescription()))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = findByDescription(g.getChildAt(i), description);
                if (f != null) return f;
            }
        }
        return null;
    }

    static void dump(View v, String indent, int depth) {
        int[] loc = new int[2];
        v.getLocationInWindow(loc);
        String line = indent + v.getClass().getSimpleName() + " " + v.getWidth() + "x" + v.getHeight() + " at " + loc[0] + "," + loc[1];
        if (v instanceof TextView) line += " text='" + ((TextView) v).getText() + "'";
        System.out.println("TREE " + line);
        if (v instanceof ViewGroup && depth < 12) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) dump(g.getChildAt(i), indent + " ", depth + 1);
        }
    }
}
