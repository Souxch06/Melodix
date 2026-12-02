package com.melodix.bridge;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * Bridge between the native Spotify account page and the shell's own settings handlers in the WebView.
 *
 * Nothing is reimplemented here. The shell already defines the actions and the state:
 *  - window.__sfToggleSpotifySetting(uri) runs one action (it persists the state and calls the player or the native layer);
 *  - window.__sfRequestSpotifySettings() sends the current rows back through AndBridge.onNativeUiData("settings", rows).
 * This class only calls those two entry points, checks the identifiers, relays the rows to the open page and reports
 * the outcome of each call. A tap is sent once: the page keeps the row disabled until the shell answers.
 */
public final class SpotifySettingsBridge {
    static final String SCREEN = "settings";
    /** How long a tapped action may wait for the shell before the page says so. */
    public static final long TIMEOUT_MS = 6000;
    /** Shell identifiers look like spotify:settings:audio_quality; anything else is refused before it reaches JavaScript. */
    static final String URI_PREFIX = "spotify:settings:";
    /** The JavaScript result of a call the shell accepted, as evaluateJavascript returns it (a JSON string). */
    static final String OK = "\"ok\"";

    /** Receives the rows of the shell, or the reason why the call could not be made. */
    public interface Listener {
        void onRows(List<Row> rows);
        void onError(String message);
    }

    /** Runs a script in the page; the result is the JSON value of the script, or null. */
    public interface Page {
        void run(String script, ValueCallback<String> result);
    }

    /** One line sent by the shell. */
    public static final class Row {
        public final String section, title, subtitle, uri, value;

        Row(String section, String title, String subtitle, String uri, String value) {
            this.section = section;
            this.title = title;
            this.subtitle = subtitle;
            this.uri = uri;
            this.value = value;
        }

        /** True for the ON/OFF switches of the shell. */
        public boolean isSwitch() { return "ON".equals(value) || "OFF".equals(value); }

        public boolean isOn() { return "ON".equals(value); }
    }

    private static WeakReference<Listener> listener;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private SpotifySettingsBridge() { }

    /** The page that waits for rows. Only one account page is open at a time; the listener is held weakly. */
    public static void listen(Listener l) {
        listener = new WeakReference<Listener>(l);
    }

    /** Called by the shell's AndBridge for every screen it sends; only the "settings" screen is used here. */
    public static void onNativeUiData(String screen, String payload) {
        if (!SCREEN.equals(screen)) return;
        final List<Row> rows;
        try {
            rows = parse(payload);
        } catch (Exception e) {
            return;   // a malformed payload is ignored; the page keeps its last rows
        }
        MAIN.post(new Runnable() {
            @Override public void run() {
                Listener l = listener == null ? null : listener.get();
                if (l != null) l.onRows(rows);
            }
        });
    }

    /** Parses the shell's row list: section, title, subtitle, uri and settingValue for each entry. */
    public static List<Row> parse(String payload) throws Exception {
        JSONArray array = new JSONArray(payload);
        List<Row> rows = new ArrayList<Row>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.getJSONObject(i);
            rows.add(new Row(o.optString("section"), o.optString("title"), o.optString("subtitle"),
                    o.optString("uri"), o.optString("settingValue")));
        }
        return rows;
    }

    /** Whether the identifier has the shell's form, spotify:settings:<lowercase_key>. */
    public static boolean isShellUri(String uri) {
        return uri != null && uri.startsWith(URI_PREFIX) && uri.length() > URI_PREFIX.length()
                && uri.substring(URI_PREFIX.length()).matches("[a-z_]+");
    }

    /** Script that runs one shell action; the value is 'ok' when the shell's handler exists. */
    public static String actionScript(String uri) {
        return "(function(){try{if(typeof window.__sfToggleSpotifySetting!=='function')return 'missing';"
                + "window.__sfToggleSpotifySetting(" + JSONObject.quote(uri) + ");return 'ok';}"
                + "catch(e){return 'error';}})()";
    }

    /** Script that asks the shell to send its current rows. */
    public static String requestScript() {
        return "(function(){try{if(typeof window.__sfRequestSpotifySettings!=='function')return 'missing';"
                + "window.__sfRequestSpotifySettings();return 'ok';}"
                + "catch(e){return 'error';}})()";
    }

    /** Runs one action on the page. The identifier must have the shell's form, and the page must be available. */
    public static void act(Page page, String uri, final Listener done) {
        if (!isShellUri(uri)) {
            done.onError("Identifiant inconnu : " + uri);
            return;
        }
        if (page == null) {
            done.onError(NOT_READY);
            return;
        }
        page.run(actionScript(uri), outcome(done));
    }

    /** Asks the shell for its current rows. */
    public static void request(Page page, final Listener done) {
        if (page == null) {
            done.onError(NOT_READY);
            return;
        }
        page.run(requestScript(), outcome(done));
    }

    static final String NOT_READY = "Spotify n'est pas prêt : ouvrez l'accueil de Melodix puis réessayez.";

    private static ValueCallback<String> outcome(final Listener done) {
        return new ValueCallback<String>() {
            @Override public void onReceiveValue(String result) {
                if (!OK.equals(result)) done.onError("Action impossible pour le moment (" + result + ").");
                // on success the shell sends the new rows itself, through onNativeUiData
            }
        };
    }

    /** The WebView of the main screen, or null when the activity has none (for example the stand-alone settings screen). */
    public static Page pageOf(Activity activity) {
        final WebView web = findWebView(activity.getWindow().getDecorView());
        if (web == null) return null;
        return new Page() {
            @Override public void run(String script, ValueCallback<String> result) {
                web.evaluateJavascript(script, result);
            }
        };
    }

    static WebView findWebView(View v) {
        if (v instanceof WebView) return (WebView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                WebView w = findWebView(g.getChildAt(i));
                if (w != null) return w;
            }
        }
        return null;
    }
}
