package com.melodix.settings.ui;

import android.content.Context;
import android.content.Intent;
import android.view.View;

/**
 * Where a settings page is shown. A page never talks to an Activity directly: it asks its host to show its view, to
 * open another page, to go back, to rebuild itself after a theme change, or to start another screen.
 * Two hosts exist: {@link ActivityHost} (a settings screen of its own) and {@link SettingsPanel} (a panel placed over
 * the main content of the app, with the mini-player and the navigation bar left in place).
 */
public interface SettingsHost {
    /** Context for resources, preferences and dialogs. */
    Context context();

    /** Replaces the content of the host with the given page view. */
    void show(View page);

    /** Opens the settings page registered for this class. */
    void push(Class<?> page);

    /** Leaves the current page. Returns false when there is nothing left to leave. */
    boolean back();

    /** Rebuilds the current page, so every colour follows a change of theme. */
    void reload();

    /** Starts another screen of the application (for example the event journal). */
    void start(Intent intent);
}
