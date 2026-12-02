import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Behaviour;
import com.melodix.settings.prefs.Preferences;
import com.melodix.settings.ui.AppearanceActivity;
import com.melodix.settings.ui.BehaviourActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Settings are stored in Melodix's preferences and read again when a page opens. Reopening a page with a new activity is
 * how these tests stand for an application restart: nothing is kept in the activity, everything comes from the store.
 * JVM tests (Robolectric), not tests on a phone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class SettingsPersistenceTest {

    @Test public void aSwitchKeepsItsDefaultThenItsNewValueAfterReopening() {
        Activity first = Robolectric.buildActivity(BehaviourActivity.class).setup().get();
        Switch labels = switchFor(first, "Libellés de la barre de navigation");
        assertTrue("default is on", labels.isChecked());
        assertTrue(new Preferences(new AndroidPrefStore(first)).get(Behaviour.NAV_LABELS));

        labels.setChecked(false);   // the user's tap
        assertFalse(new Preferences(new AndroidPrefStore(first)).get(Behaviour.NAV_LABELS));

        Activity reopened = Robolectric.buildActivity(BehaviourActivity.class).setup().get();   // "restart"
        assertFalse("the page shows the stored value", switchFor(reopened, "Libellés de la barre de navigation").isChecked());
    }

    @Test public void aChoiceKeepsItsSelectionAfterReopening() {
        Activity first = Robolectric.buildActivity(AppearanceActivity.class).setup().get();
        textFor(first, "Sombre").performClick();   // theme choice: saved, page rebuilt
        assertEquals("dark", new Preferences(new AndroidPrefStore(first)).get(Appearance.THEME));

        Activity reopened = Robolectric.buildActivity(AppearanceActivity.class).setup().get();
        assertTrue("the dark theme is shown as selected", textFor(reopened, "Sombre").isSelected());
        assertFalse(textFor(reopened, "Automatique").isSelected());
    }

    @Test public void aSliderKeepsItsValueAfterReopening() {
        Activity first = Robolectric.buildActivity(AppearanceActivity.class).setup().get();
        SeekBar glass = seekFor(first, "Intensité du Glass");
        // the user moves the thumb: the slider reports a change from the user, which is what saves it
        userSeeks(glass, 40);
        assertEquals(40, new Preferences(new AndroidPrefStore(first)).get(Appearance.GLASS_INTENSITY).intValue());

        Activity reopened = Robolectric.buildActivity(AppearanceActivity.class).setup().get();
        assertEquals(40, seekFor(reopened, "Intensité du Glass").getProgress());
    }

    @Test public void aProgrammaticChangeIsNotSaved() {
        Activity first = Robolectric.buildActivity(AppearanceActivity.class).setup().get();
        SeekBar glass = seekFor(first, "Intensité du Glass");
        glass.setProgress(10);   // not from the user: the stored value must not move
        assertEquals(60, new Preferences(new AndroidPrefStore(first)).get(Appearance.GLASS_INTENSITY).intValue());
    }

    /** The listener the page attached to the slider, read from the framework field: the same call a user's drag makes. */
    private static void userSeeks(SeekBar seek, int value) {
        try {
            for (Class<?> c = seek.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    java.lang.reflect.Field f = c.getDeclaredField("mOnSeekBarChangeListener");
                    f.setAccessible(true);
                    SeekBar.OnSeekBarChangeListener l = (SeekBar.OnSeekBarChangeListener) f.get(seek);
                    l.onProgressChanged(seek, value, true);
                    return;
                } catch (NoSuchFieldException e) { /* look in the superclass */ }
            }
        } catch (Exception e) {
            throw new AssertionError("could not reach the slider listener: " + e);
        }
        throw new AssertionError("slider listener not found");
    }

    private static Switch switchFor(Activity a, String description) {
        Switch s = (Switch) find(a.getWindow().getDecorView(), Switch.class, description);
        assertNotNull("switch " + description, s);
        return s;
    }

    private static SeekBar seekFor(Activity a, String description) {
        SeekBar s = (SeekBar) find(a.getWindow().getDecorView(), SeekBar.class, description);
        assertNotNull("slider " + description, s);
        return s;
    }

    private static TextView textFor(Activity a, String text) {
        TextView t = findText(a.getWindow().getDecorView(), text);
        assertNotNull("text " + text, t);
        return t;
    }

    private static View find(View v, Class<?> type, String description) {
        if (type.isInstance(v) && description.equals(String.valueOf(v.getContentDescription()))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = find(g.getChildAt(i), type, description);
                if (f != null) return f;
            }
        }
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
}
