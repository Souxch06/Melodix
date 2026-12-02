package com.melodix.settings.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;

/** Hosts a settings page in its own Activity, as the settings screens have always been shown. */
final class ActivityHost implements SettingsHost {
    private final Activity activity;

    ActivityHost(Activity activity) {
        this.activity = activity;
    }

    @Override public Context context() { return activity; }

    @Override public void show(View page) { activity.setContentView(page); }

    @Override public void push(Class<?> page) { activity.startActivity(new Intent(activity, page)); }

    @Override public boolean back() {
        activity.finish();
        return true;
    }

    @Override public void reload() { activity.recreate(); }

    @Override public void start(Intent intent) { activity.startActivity(intent); }
}
