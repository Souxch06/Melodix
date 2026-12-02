import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.melodix.bridge.NativeHooks;
import com.melodix.bridge.SpotifySettingsBridge;
import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Behaviour;
import com.melodix.settings.prefs.Pref;
import com.melodix.settings.prefs.Preferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

/**
 * What the existing app calls from the Melodix modules at every launch: AndBridge's constructor calls NativeHooks.init
 * outside any try block, so a failure of the class itself (not of the method body) would take the whole launch down.
 * These tests run that first call and the other entry points on data left by earlier versions and on hostile arguments.
 * JVM tests (Robolectric): they prove the module code does not throw there, not that the app starts on a phone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class ModuleStartupTest {
    private Context context;

    @Before public void freshProcess() throws Exception {
        context = RuntimeEnvironment.getApplication();
        // a new process: the hooks have not been initialised yet
        clear("router");
        clear("events");
        context.getSharedPreferences(AndroidPrefStore.FILE, Context.MODE_PRIVATE).edit().clear().commit();
    }

    private static void clear(String field) throws Exception {
        Field f = NativeHooks.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(null, null);
    }

    private SharedPreferences store() {
        return context.getSharedPreferences(AndroidPrefStore.FILE, Context.MODE_PRIVATE);
    }

    @Test public void theFirstCallAndBridgeMakesBuildsTheBridge() {
        NativeHooks.init(context);   // AndBridge.<init>: the call is not protected by the app
        assertNotNull("init completed and the event log exists", NativeHooks.events());
        NativeHooks.init(context);   // a second AndBridge (new WebView) must be harmless
        assertNotNull(NativeHooks.events());
        assertNotNull(NativeHooks.library());
    }

    @Test public void initToleratesEveryVersionNumberAnEarlierBuildCouldHaveLeft() throws Exception {
        String[] versions = {null, "", " ", "0", "1", "2", "99", "-1", "banana", "1.5", "٣", new String(new char[5000]).replace('\0', '9')};
        for (String version : versions) {
            clear("router");
            clear("events");
            SharedPreferences.Editor e = store().edit();
            if (version == null) e.remove(Preferences.VERSION_KEY); else e.putString(Preferences.VERSION_KEY, version);
            e.commit();
            NativeHooks.init(context);
            assertNotNull("init completed with stored version [" + version + "]", NativeHooks.events());
        }
    }

    @Test public void everyPreferenceReadsItsDefaultWhenTheStoredValueIsUnusable() {
        Preferences prefs = new Preferences(new AndroidPrefStore(context));
        String[] garbage = {"", " ", "null", "maybe", "-999999999999", "99999999999999999999", "#GGGGGG", "\u0000", "{\"a\":1}", "x"};
        java.util.List<Pref<?>> all = new java.util.ArrayList<Pref<?>>(Appearance.ALL);
        all.addAll(Behaviour.ALL);
        assertFalse("there are preferences to check", all.isEmpty());
        for (Pref<?> pref : all) {
            for (String value : garbage) {
                store().edit().putString(pref.id, value).commit();
                Object read = prefs.get(pref);
                assertNotNull(pref.id + " reads something for [" + value + "]", read);
            }
            store().edit().remove(pref.id).commit();
            assertEquals(pref.id + " reads its default when nothing is stored", pref.defaultValue, prefs.get(pref));
        }
        prefs.migrate();   // runs at every start and must not throw on this data either
    }

    @Test public void entryPointsNeverThrowOnHostileArguments() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        NativeHooks.init(null);
        NativeHooks.onMediaItemsLoaded(null, null);
        NativeHooks.onMediaItemsLoaded("spotify:playlist:x", null);
        NativeHooks.onMediaItemsLoaded("spotify:playlist:x", "{");
        NativeHooks.onMediaItemsLoaded("spotify:playlist:x", "[]");
        NativeHooks.onMediaItemsLoaded(NativeHooks.LIKED_URI, "not json at all");
        NativeHooks.onMediaItemsLoaded("spotify:artist:y", "[]");
        NativeHooks.init(context);
        NativeHooks.onMediaItemsLoaded(NativeHooks.LIKED_URI, "[]");
        NativeHooks.onMediaItemsLoaded("spotify:album:z", "{\"x\":");
        NativeHooks.attachSettingsEntries(activity);
        NativeHooks.attachSettingsEntries(null);
        NativeHooks.openAppearance(null);
        NativeHooks.openSettingsHub(null);
        assertFalse("no settings panel is open, so back is not consumed", NativeHooks.handleBack(activity));
        assertFalse(NativeHooks.handleBack(null));
        SpotifySettingsBridge.onNativeUiData(null, null);
        SpotifySettingsBridge.onNativeUiData("settings", null);
        SpotifySettingsBridge.onNativeUiData("settings", "not json");
        SpotifySettingsBridge.onNativeUiData("settings", "[{\"title\":1},null,3]");
        SpotifySettingsBridge.onNativeUiData("home", "[]");
        ShadowLooper.idleMainLooper();
    }

    @Test public void theSettingsRowFallsBackToAnActivityWhenThereIsNoMainContentArea() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        NativeHooks.openSettingsHub(activity);
        ShadowLooper.idleMainLooper();
        Intent next = shadowOf(activity).getNextStartedActivity();
        assertNotNull("the hub opens as an activity when the main screen has no content area", next);
        assertEquals("com.melodix.settings.ui.SettingsHubActivity", next.getComponent().getClassName());
    }

    @Test public void theHookClassesLoadAndInitialiseOnTheirOwn() throws Exception {
        // class loading and static initialisation alone, as the first AndBridge does, with nothing else created
        assertNotNull(Class.forName("com.melodix.bridge.NativeHooks", true, getClass().getClassLoader()));
        assertNotNull(Class.forName("com.melodix.bridge.SpotifySettingsBridge", true, getClass().getClassLoader()));
        Field f = NativeHooks.class.getDeclaredField("router");
        f.setAccessible(true);
        assertNull("nothing has run yet in this process", f.get(null));
    }
}
