import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Preferences;
import com.melodix.settings.ui.AppearanceActivity;
import com.melodix.settings.ui.BehaviourActivity;
import com.melodix.settings.ui.SettingsHubActivity;
import com.melodix.settings.ui.SettingsPanel;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The settings panel inside the main screen (JVM, Robolectric). A stand-in main screen has the same shape as the app's:
 * a content area, a mini-player and a navigation bar. These tests run on the JVM, not on a phone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class SettingsPanelTest {
    private Activity main;
    private LinearLayout screen;
    private View content;
    private View mini;
    private View nav;
    private List<View> before;

    @Before public void buildMainScreen() {
        ActivityController<Activity> c = Robolectric.buildActivity(Activity.class).setup();
        main = c.get();
        screen = new LinearLayout(main);
        screen.setOrientation(LinearLayout.VERTICAL);
        content = new TextView(main);
        ((TextView) content).setText("Contenu principal");
        mini = new TextView(main);
        ((TextView) mini).setText("Mini-lecteur");
        nav = new TextView(main);
        ((TextView) nav).setText("Navigation");
        screen.addView(content, new LinearLayout.LayoutParams(-1, 0, 1f));
        screen.addView(mini);
        screen.addView(nav);
        main.setContentView(screen);
        before = new ArrayList<View>();
        for (int i = 0; i < screen.getChildCount(); i++) before.add(screen.getChildAt(i));
    }

    @Test public void openPutsThePanelAboveTheContentAndKeepsMiniPlayerAndNavigation() {
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, null);

        assertTrue(panel.isOpen());
        assertEquals(4, screen.getChildCount());
        assertEquals(screen.indexOfChild(content) + 1, screen.indexOfChild(childOfType(screen, FrameLayout.class)));
        assertSame(mini, screen.getChildAt(2));
        assertSame(nav, screen.getChildAt(3));
        assertEquals(View.VISIBLE, mini.getVisibility());
        assertEquals(View.VISIBLE, nav.getVisibility());
    }

    @Test public void openedPanelShowsTheCategoryRows() {
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, null);
        assertNotNull(findText(screen, "Paramètres"));
        assertNotNull(findText(screen, "Apparence"));
        assertNotNull(findText(screen, "Stockage et diagnostic"));
    }

    @Test public void tappingACategoryRowOpensItsPageInsideThePanel() {
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, null);
        View row = clickableRowOf(findText(screen, "Apparence"));
        assertNotNull(row);
        row.performClick();
        assertNotNull("appearance page opened in the panel", findText(screen, "Surfaces"));
    }

    @Test public void backPopsThePageThenClosesThePanel() {
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, null);
        panel.push(AppearanceActivity.class);
        assertNotNull(findText(screen, "Surfaces"));

        assertTrue(panel.handleBack());        // Appearance -> hub
        assertTrue(panel.isOpen());
        assertNotNull(findText(screen, "Stockage et diagnostic"));

        assertTrue(panel.handleBack());        // hub -> closed
        assertFalse(panel.isOpen());
        assertFalse(panel.handleBack());       // nothing left for the panel to consume
    }

    @Test public void closingRestoresTheMainScreenExactly() {
        final int[] closed = {0};
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, new Runnable() { @Override public void run() { closed[0]++; } });
        panel.push(BehaviourActivity.class);
        panel.close();

        assertEquals(1, closed[0]);
        assertEquals(before.size(), screen.getChildCount());
        for (int i = 0; i < before.size(); i++) assertSame("child " + i + " changed", before.get(i), screen.getChildAt(i));
        assertEquals(View.VISIBLE, mini.getVisibility());
        assertEquals(View.VISIBLE, nav.getVisibility());
        panel.close();                          // closing twice is harmless
        assertEquals(1, closed[0]);
    }

    @Test public void miniPlayerViewIsNotRecreatedWhileSettingsAreOpen() {
        View miniBefore = mini;
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, null);
        panel.push(AppearanceActivity.class);
        panel.close();
        assertSame(miniBefore, mini);
        assertSame(miniBefore, screen.getChildAt(screen.indexOfChild(miniBefore)));
    }

    @Test public void openingTwiceIsRefused() {
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, null);
        try {
            panel.open(screen, content, SettingsHubActivity.class, null);
            throw new AssertionError("second open must be refused");
        } catch (IllegalStateException expected) {
            // one panel at a time
        }
    }

    @Test public void openingAPageDoesNotChangeSavedPreferences() {
        Preferences prefs = new Preferences(new AndroidPrefStore(main));
        prefs.set(Appearance.THEME, "dark");
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, null);
        panel.push(AppearanceActivity.class);
        panel.close();
        assertEquals("dark", new Preferences(new AndroidPrefStore(main)).get(Appearance.THEME));
    }

    @Test public void reloadRebuildsTheCurrentPage() {
        SettingsPanel panel = new SettingsPanel(main);
        panel.open(screen, content, SettingsHubActivity.class, null);
        panel.push(AppearanceActivity.class);
        panel.reload();
        assertNotNull(findText(screen, "Surfaces"));
    }

    private static View childOfType(ViewGroup parent, Class<?> type) {
        for (int i = 0; i < parent.getChildCount(); i++) if (type.isInstance(parent.getChildAt(i))) return parent.getChildAt(i);
        return null;
    }

    private static TextView findText(View v, String text) {
        if (v instanceof TextView && text.equals(String.valueOf(((TextView) v).getText()))) return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView t = findText(g.getChildAt(i), text);
                if (t != null) return t;
            }
        }
        return null;
    }

    /** The row is the nearest clickable ancestor of its title. */
    private static View clickableRowOf(View v) {
        View p = v;
        while (p != null && !p.isClickable()) p = p.getParent() instanceof View ? (View) p.getParent() : null;
        return p;
    }
}
