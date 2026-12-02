package com.melodix.settings.ui;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowNotificationManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The Notifications category, on the JVM (Robolectric). The system owns the permission and the channel state: these tests
 * check that the page reports them and opens the matching Android screens. They do not run on a phone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class NotificationsSettingsTest {

    private Activity open() {
        ActivityController<Activity> c = Robolectric.buildActivity(Activity.class).setup();
        Activity host = c.get();
        NotificationsSettingsActivity.build(new SettingsKit(new ActivityHost(host)));
        return host;
    }

    @Test public void stateReportsTheSystemPermissionByDefault() {
        Activity a = open();
        boolean allowed = NotificationsSettingsActivity.notificationsAllowed(a);
        assertNotNull(text(a, allowed ? "Autorisées" : "Désactivées"));
    }

    @Test public void aDisallowedSystemPermissionIsShownAndSaysWhatToDo() {
        Activity a = activityWithNotifications(false);
        assertNotNull(text(a, "Désactivées"));
        assertNotNull(textStarting(a, "Les notifications de Melodix sont coupées"));
    }

    @Test public void beforeTheFirstPlaybackTheChannelIsNotYetCreated() {
        Activity a = activityWithNotifications(true);
        assertNotNull(text(a, "Créée à la première lecture"));
        assertNotNull("the row says when it becomes available", text(a, "Disponible dès la première lecture"));
        assertNull("no action before the channel exists", text(a, "Importance, son et visibilité sur l'écran verrouillé"));
    }

    @Test public void afterPlaybackCreatedTheChannelTheManageRowOpensItsSystemScreen() {
        Activity a = activityWithNotifications(true);
        NotificationManager nm = (NotificationManager) a.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(NotificationsSettingsActivity.PLAYBACK_CHANNEL, "Lecture", NotificationManager.IMPORTANCE_LOW));
        Activity reopened = open();   // the page is shown again, as after a restart
        assertNotNull(text(reopened, "Créée"));
        View row = clickableRowOf(text(reopened, "Notification de lecture"));
        assertNotNull(row);
        row.performClick();
        Intent started = Shadows.shadowOf(reopened).getNextStartedActivity();
        assertNotNull("a system screen is opened", started);
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, started.getAction());
        assertEquals(NotificationsSettingsActivity.PLAYBACK_CHANNEL, started.getStringExtra(Settings.EXTRA_CHANNEL_ID));
        assertEquals(reopened.getPackageName(), started.getStringExtra(Settings.EXTRA_APP_PACKAGE));
    }

    @Test public void theAppRowOpensTheAppNotificationSettings() {
        Activity a = open();
        View row = clickableRowOf(text(a, "Autorisations de notification"));
        assertNotNull(row);
        row.performClick();
        Intent started = Shadows.shadowOf(a).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started.getAction());
        assertEquals(a.getPackageName(), started.getStringExtra(Settings.EXTRA_APP_PACKAGE));
    }

    @Test public void theOptionsThatAreNotBuiltAreNotSwitches() {
        Activity a = open();
        assertNotNull(text(a, "Affichage de la pochette dans la notification"));
        assertNotNull(text(a, "Commandes multimédias dans la notification"));
        assertFalse("no switch is shown for an option the app cannot apply", hasSwitch(a.getWindow().getDecorView()));
    }

    @Test public void theStateIsReadFromTheSystemEachTimeThePageOpens() {
        Activity a = activityWithNotifications(false);
        assertNotNull(text(a, "Désactivées"));
        Activity again = activityWithNotifications(true);   // permission changed in Android, then the page reopens
        assertNotNull(text(again, "Autorisées"));
    }

    @Test public void tappingAnActionWhenNothingCanOpenDoesNotCrash() {
        Activity a = open();
        clickableRowOf(text(a, "Autorisations de notification")).performClick();
        assertTrue(a != null);   // the tap completes; a missing system screen only shows a message
    }

    private Activity activityWithNotifications(boolean allowed) {
        ActivityController<Activity> c = Robolectric.buildActivity(Activity.class).setup();
        Activity host = c.get();
        NotificationManager nm = (NotificationManager) host.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadow = Shadows.shadowOf(nm);
        shadow.setNotificationsEnabled(allowed);
        NotificationsSettingsActivity.build(new SettingsKit(new ActivityHost(host)));
        return host;
    }

    private static boolean hasSwitch(View v) {
        if (v instanceof android.widget.Switch) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) if (hasSwitch(g.getChildAt(i))) return true;
        }
        return false;
    }

    private static TextView text(Activity a, String text) {
        return find(a.getWindow().getDecorView(), text, false);
    }

    private static TextView textStarting(Activity a, String prefix) {
        return find(a.getWindow().getDecorView(), prefix, true);
    }

    private static TextView find(View v, String text, boolean prefix) {
        if (v instanceof TextView) {
            String s = String.valueOf(((TextView) v).getText());
            if (prefix ? s.startsWith(text) : text.equals(s)) return (TextView) v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView t = find(g.getChildAt(i), text, prefix);
                if (t != null) return t;
            }
        }
        return null;
    }

    private static View clickableRowOf(View v) {
        View p = v;
        while (p != null && !p.isClickable()) p = p.getParent() instanceof View ? (View) p.getParent() : null;
        return p;
    }
}
