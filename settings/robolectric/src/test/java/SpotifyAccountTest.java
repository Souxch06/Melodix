package com.melodix.settings.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ValueCallback;
import android.widget.Switch;
import android.widget.TextView;

import com.melodix.bridge.SpotifySettingsBridge;
import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Preferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The native Spotify account page against a fake shell page (JVM, Robolectric). The fake page records the scripts the
 * bridge sends and answers like the shell does. These tests run on the JVM, not on a phone; the shell's own handlers are
 * checked separately by the identifier test in scripts/test_spotify_settings_bridge.py.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class SpotifyAccountTest {
    private static final String ROWS = "["
            + "{\"section\":\"Compte Spotify\",\"title\":\"Compte : Lucas\",\"subtitle\":\"Session Spotify active\",\"uri\":\"spotify:settings:account_info\",\"settingValue\":\"Connecté\"},"
            + "{\"section\":\"Compte Spotify\",\"title\":\"Se déconnecter de Spotify\",\"subtitle\":\"Fermer la session\",\"uri\":\"spotify:settings:logout\",\"settingValue\":\"Déconnexion\"},"
            + "{\"section\":\"Qualité sonore\",\"title\":\"Qualité du streaming audio\",\"subtitle\":\"Débit\",\"uri\":\"spotify:settings:audio_quality\",\"settingValue\":\"Très élevée (320 kbit/s)\"},"
            + "{\"section\":\"Qualité sonore\",\"title\":\"Normaliser le volume\",\"subtitle\":\"Même niveau sonore\",\"uri\":\"spotify:settings:normalize_volume\",\"settingValue\":\"ON\"},"
            + "{\"section\":\"Qualité sonore\",\"title\":\"Économiseur de données\",\"subtitle\":\"Réduire la consommation\",\"uri\":\"spotify:settings:data_saver\",\"settingValue\":\"OFF\"},"
            + "{\"section\":\"Nettoyage\",\"title\":\"Vider le cache de l'application\",\"subtitle\":\"Recherches et pochettes\",\"uri\":\"spotify:settings:clear_cache\",\"settingValue\":\"Vider\"}"
            + "]";

    private Activity activity;
    private SettingsKit kit;
    private final List<String> scripts = new ArrayList<String>();
    private String answer = "\"ok\"";

    @Before public void openPage() {
        ActivityController<Activity> c = Robolectric.buildActivity(Activity.class).setup();
        activity = c.get();
        kit = new SettingsKit(new ActivityHost(activity));
        scripts.clear();
        SpotifyAccountPage.show(kit, new SpotifySettingsBridge.Page() {
            @Override public void run(String script, ValueCallback<String> result) {
                scripts.add(script);
                result.onReceiveValue(answer);
            }
        });
        flushMain();
    }

    @Test public void theShellRowsAreRenderedWithTheirRealState() {
        deliver(ROWS);
        assertNotNull(findText("Compte : Lucas"));
        assertNotNull(findText("Qualité du streaming audio"));
        assertNotNull(findText("Vider le cache de l'application"));
        assertTrue(switchFor("Normaliser le volume").isChecked());
        assertFalse(switchFor("Économiseur de données").isChecked());
        assertNotNull(findText("Qualité du streaming audio"));
    }

    @Test public void aSwitchTapSendsOneShellCallAndIgnoresRepeatedTaps() {
        deliver(ROWS);
        int before = scripts.size();
        clickableRowOf(findText("Économiseur de données")).performClick();
        clickableRowOf(findText("Économiseur de données")).performClick();   // busy: ignored
        assertEquals(before + 1, scripts.size());
        assertTrue(scripts.get(scripts.size() - 1).contains("__sfToggleSpotifySetting(\"spotify:settings:data_saver\")"));
    }

    @Test public void theRowIsAvailableAgainOnceTheShellAnswered() {
        deliver(ROWS);
        clickableRowOf(findText("Économiseur de données")).performClick();
        deliver(ROWS);                                                       // the shell's new rows
        int before = scripts.size();
        clickableRowOf(findText("Normaliser le volume")).performClick();
        assertEquals(before + 1, scripts.size());
    }

    @Test public void logoutNeedsConfirmationAndRunsTheShellLogout() {
        deliver(ROWS);
        int before = scripts.size();
        clickableRowOf(findText("Se déconnecter de Spotify")).performClick();
        assertEquals("nothing is sent before the user confirms", before, scripts.size());
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        flushMain();
        assertEquals("cancel sends nothing", before, scripts.size());

        clickableRowOf(findText("Se déconnecter de Spotify")).performClick();
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        flushMain();
        assertEquals(before + 1, scripts.size());
        assertTrue(scripts.get(scripts.size() - 1).contains("spotify:settings:logout"));
    }

    @Test public void cacheClearingAsksForConfirmationToo() {
        deliver(ROWS);
        int before = scripts.size();
        clickableRowOf(findText("Vider le cache de l'application")).performClick();
        assertEquals(before, scripts.size());
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        flushMain();
        assertEquals(before + 1, scripts.size());
        assertTrue(scripts.get(scripts.size() - 1).contains("spotify:settings:clear_cache"));
    }

    @Test public void aShellErrorIsReportedOnThePage() {
        deliver(ROWS);
        answer = "\"missing\"";
        clickableRowOf(findText("Normaliser le volume")).performClick();
        flushMain();
        assertNotNull(findTextStartingWith("Erreur : Action impossible"));
    }

    @Test public void aSilentShellIsReportedAfterTheTimeout() {
        deliver(ROWS);
        answer = "\"ok\"";
        // the shell accepts the call but sends no rows: the page says so instead of staying busy forever
        clickableRowOf(findText("Normaliser le volume")).performClick();
        ShadowLooper.idleMainLooper(SpotifySettingsBridge.TIMEOUT_MS + 1, TimeUnit.MILLISECONDS);
        assertNotNull(findTextStartingWith("Aucune réponse de Spotify"));
    }

    @Test public void withoutAShellPageTheUserIsTold() {
        ActivityController<Activity> c = Robolectric.buildActivity(Activity.class).setup();
        SettingsKit other = new SettingsKit(new ActivityHost(c.get()));
        SpotifyAccountPage.show(other, null);
        flushMain();
        assertNotNull(findStarting(c.get().getWindow().getDecorView(), "Erreur : Spotify n'est pas prêt"));
    }

    @Test public void unknownIdentifiersNeverReachJavaScript() {
        final int[] calls = {0};
        SpotifySettingsBridge.act(new SpotifySettingsBridge.Page() {
            @Override public void run(String script, ValueCallback<String> result) { calls[0]++; }
        }, "spotify:settings:../evil", new SpotifySettingsBridge.Listener() {
            @Override public void onRows(List<SpotifySettingsBridge.Row> rows) { }
            @Override public void onError(String message) { }
        });
        assertEquals(0, calls[0]);
    }

    @Test public void openingTheAccountPageKeepsMelodixPreferences() {
        Preferences prefs = new Preferences(new AndroidPrefStore(activity));
        prefs.set(Appearance.THEME, "dark");
        deliver(ROWS);
        clickableRowOf(findText("Normaliser le volume")).performClick();
        assertEquals("dark", new Preferences(new AndroidPrefStore(activity)).get(Appearance.THEME));
    }

    /** The rows the real shell JavaScript sent (captured by settings/shell-tests): locked rows must not be actionable. */
    @Test public void rowsCapturedFromTheRealShellAreRenderedHonestly() throws Exception {
        java.io.InputStream in = getClass().getResourceAsStream("/shell-settings-rows.json");
        assertNotNull("fixture from the real shell is missing", in);
        java.util.Scanner scanner = new java.util.Scanner(in, "UTF-8").useDelimiter("\\A");
        String json = scanner.hasNext() ? scanner.next() : "";
        deliver(json);
        org.json.JSONArray rows = new org.json.JSONArray(json);
        int locked = 0, actionable = 0;
        for (int i = 0; i < rows.length(); i++) {
            org.json.JSONObject o = rows.getJSONObject(i);
            String title = o.getString("title");
            if (title.isEmpty()) continue;
            View t = findText(title);
            if (t == null) continue;             // rows of a section that is not shown are not checked here
            if (o.getString("uri").isEmpty()) {
                locked++;
                assertFalse("locked row is tappable: " + title, isInsideClickable(t));
            } else {
                actionable++;
                assertTrue("actionable row is not tappable: " + title, isInsideClickable(t));
            }
        }
        assertTrue("the capture has locked rows", locked > 0);
        assertTrue("the capture has actionable rows", actionable > 0);
        // a tap on a locked row never reaches the shell
        int before = scripts.size();
        for (int i = 0; i < rows.length(); i++) {
            org.json.JSONObject o = rows.getJSONObject(i);
            View t = findText(o.getString("title"));
            if (t != null && o.getString("uri").isEmpty()) {
                View p = t;
                while (p != null && !p.isClickable()) p = p.getParent() instanceof View ? (View) p.getParent() : null;
                if (p != null) p.performClick();
            }
        }
        assertEquals("no locked row sent anything to the shell", before, scripts.size());
    }

    private boolean isInsideClickable(View v) {
        for (View p = v; p != null; p = p.getParent() instanceof View ? (View) p.getParent() : null) {
            if (p.isClickable()) return true;
        }
        return false;
    }

    private void deliver(String json) {
        SpotifySettingsBridge.onNativeUiData("settings", json);
        flushMain();
    }

    private static void flushMain() {
        ShadowLooper.idleMainLooper();
    }

    private Switch switchFor(String title) {
        View row = clickableRowOf(findText(title));
        return (Switch) findFirst(row, Switch.class);
    }

    private static View findFirst(View v, Class<?> type) {
        if (type.isInstance(v)) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = findFirst(g.getChildAt(i), type);
                if (f != null) return f;
            }
        }
        return null;
    }

    private View findText(String text) {
        return findText(activity.getWindow().getDecorView(), text);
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

    private TextView findTextStartingWith(String prefix) {
        return findStarting(activity.getWindow().getDecorView(), prefix);
    }

    private static TextView findStarting(View v, String prefix) {
        if (v instanceof TextView && String.valueOf(((TextView) v).getText()).startsWith(prefix)) return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView t = findStarting(g.getChildAt(i), prefix);
                if (t != null) return t;
            }
        }
        return null;
    }

    /** The row is the nearest clickable ancestor of its title. */
    private static View clickableRowOf(View v) {
        View p = v;
        while (p != null && !p.isClickable()) p = p.getParent() instanceof View ? (View) p.getParent() : null;
        assertNotNull("no clickable row for this title", p);
        return p;
    }
}
