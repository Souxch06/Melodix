package com.melodix.bridge;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The part of the native "Compte Spotify" page that mirrors the controls of Spotify's own preferences page.
 *
 * The mirror itself is the asset spotify_prefs_mirror.js: it reads the page Spotify serves and operates its own
 * switches and lists. This class only builds the scripts that run it in the WebView, validates the keys that are sent
 * back, and reads the answers. No token and no request is involved; nothing here knows a particular Spotify setting.
 */
public final class SpotifyPrefsMirror {
    public static final String ASSET = "spotify_prefs_mirror.js";
    /** The page to open so that the mirror can read the settings (the same address the script carries). */
    public static final String PREFERENCES_URL = "https://open.spotify.com/preferences";
    /** The only form of key the native side forwards: letters and underscores, as the shell identifiers. */
    private static final Pattern KEY = Pattern.compile("pref_[a-z]+_[a-z]{5}");

    private SpotifyPrefsMirror() { }

    /** One line of the mirror: a switch (value ON/OFF) or a choice (value is the current option). */
    public static final class Row {
        public final String section, title, subtitle, key, kind, value;
        public final boolean locked;

        Row(String section, String title, String subtitle, String key, String kind, String value, boolean locked) {
            this.section = section;
            this.title = title;
            this.subtitle = subtitle;
            this.key = key;
            this.kind = kind;
            this.value = value;
            this.locked = locked;
        }

        public boolean isSwitch() { return "toggle".equals(kind); }

        public boolean isOn() { return "ON".equals(value); }
    }

    /** What one reading of the page gave: whether it is the preferences page, its rows, or the reason it failed. */
    public static final class Snapshot {
        public final boolean onPage;
        public final List<Row> rows;
        public final String error;

        Snapshot(boolean onPage, List<Row> rows, String error) {
            this.onPage = onPage;
            this.rows = rows;
            this.error = error;
        }
    }

    public static boolean isKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    /** The script of the mirror, read from the application's assets; null when this build does not carry it. */
    public static String load(Context context) {
        InputStream in = null;
        try {
            in = context.getAssets().open(ASSET);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            return new String(out.toByteArray(), "UTF-8");
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) { }
            }
        }
    }

    /** Loads the mirror into the page (once per page) and returns {page, rows} as a JSON string. */
    public static String rowsScript(String mirrorJs) {
        return "(function(){try{" + mirrorJs + "\n;var m=window.__sfSpotifyPrefs;"
                + "if(!m)return JSON.stringify({error:'missing'});"
                + "return JSON.stringify({page:m.onPage(),rows:m.rows()});"
                + "}catch(e){return JSON.stringify({error:String(e&&e.message||e)});}})()";
    }

    /** Operates one control of the page. The key is validated first: anything else never reaches JavaScript. */
    public static String applyScript(String mirrorJs, String key) {
        if (!isKey(key)) throw new IllegalArgumentException("not a mirror key: " + key);
        return "(function(){try{" + mirrorJs + "\n;var m=window.__sfSpotifyPrefs;"
                + "if(!m)return 'missing';return m.apply(" + JSONObject.quote(key) + ")?'ok':'refused';"
                + "}catch(e){return 'error';}})()";
    }

    /** Opens Spotify's preferences page in the player, through the same native loader the shell uses. */
    public static String openScript() {
        return "(function(){try{var b=window.AndBridge;"
                + "if(!b||typeof b.loadWebPlayerUrl!=='function')return 'missing';"
                + "b.loadWebPlayerUrl(" + JSONObject.quote(PREFERENCES_URL) + ");return 'ok';"
                + "}catch(e){return 'error';}})()";
    }

    /** evaluateJavascript hands back the JSON of the result: a string comes quoted. Returns the string, or null. */
    public static String unwrap(String raw) {
        if (raw == null || raw.isEmpty() || "null".equals(raw)) return null;
        try {
            Object value = new JSONTokener(raw).nextValue();
            return value instanceof String ? (String) value : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** The outcome word of applyScript or openScript: ok, refused, missing or error. */
    public static String outcome(String raw) {
        String word = unwrap(raw);
        if ("ok".equals(word) || "refused".equals(word) || "missing".equals(word)) return word;
        return "error";
    }

    /** Reads the answer of rowsScript. Never throws: a bad answer becomes a snapshot with an error. */
    public static Snapshot parse(String raw) {
        List<Row> rows = new ArrayList<Row>();
        String text = unwrap(raw);
        if (text == null) return new Snapshot(false, rows, "Aucune réponse de la page.");
        try {
            JSONObject o = new JSONObject(text);
            if (o.has("error")) return new Snapshot(false, rows, "Lecture impossible (" + o.optString("error") + ").");
            JSONArray array = o.optJSONArray("rows");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject r = array.getJSONObject(i);
                    String key = r.optString("key");
                    if (!isKey(key)) continue;   // a line with another key could not be operated: it is not shown
                    rows.add(new Row(r.optString("section"), r.optString("title"), r.optString("subtitle"), key,
                            r.optString("kind"), r.optString("value"), r.optBoolean("locked")));
                }
            }
            return new Snapshot(o.optBoolean("page"), rows, null);
        } catch (Exception e) {
            return new Snapshot(false, rows, "Réponse illisible de la page.");
        }
    }
}
