package com.melodix.settings.prefs;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * SharedPreferences-backed store for Melodix settings. Its own file, so it never touches
 * the Spotify or playback preferences that already exist in the app.
 */
public final class AndroidPrefStore implements PrefStore {
    public static final String FILE = "melodix_settings_v1";

    private final SharedPreferences prefs;

    public AndroidPrefStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    @Override public String readRaw(String id) { return prefs.getString(id, null); }

    @Override public void writeRaw(String id, String raw) { prefs.edit().putString(id, raw).apply(); }

    @Override public void remove(String id) { prefs.edit().remove(id).apply(); }
}
