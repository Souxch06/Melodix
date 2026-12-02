package com.melodix.settings.ui;

import android.app.Activity;
import android.os.Bundle;

/** Stand-alone host of the Spotify account page; the settings panel shows the same page through SettingsPages. */
public final class SpotifyAccountActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SpotifyAccountPage.build(new SettingsKit(new ActivityHost(this)));
    }
}
