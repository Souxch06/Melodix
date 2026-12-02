package com.melodix.settings.ui;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

/**
 * Notifications. Melodix creates one channel for the playback notification (the id is set in WebService). Android owns
 * its importance, sound and lock-screen visibility once the channel exists, and the app is not allowed to change them:
 * so this page reports the real state and opens the system settings for them. No switch here is a copy of a setting
 * the app cannot apply.
 */
public final class NotificationsSettingsActivity extends Activity {
    /** The playback channel id, as created by WebService (the literal "SpotifuckChannel" in its smali). */
    static final String PLAYBACK_CHANNEL = "SpotifuckChannel";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(new SettingsKit(new ActivityHost(this)));
    }

    /** The page content, shown in this activity or in the settings panel of the main screen. */
    static void build(SettingsKit kit) {
        final Context context = kit.context();
        LinearLayout body = kit.open("Notifications", true);
        boolean allowed = notificationsAllowed(context);

        kit.section(body, "État");
        kit.infoRow(body, "Notifications de Melodix", allowed ? "Autorisées" : "Désactivées");
        kit.infoRow(body, "Canal de lecture", channelState(context));
        kit.note(body, allowed
                ? "Ces réglages sont ceux d'Android : Melodix les affiche ici mais ne peut pas les modifier à votre place."
                : "Les notifications de Melodix sont coupées dans Android. Réactivez-les pour voir les commandes du lecteur.");

        kit.section(body, "Gérer dans Android");
        if (channelExists(context)) {
            kit.actionRow(body, "Notification de lecture", "Importance, son et visibilité sur l'écran verrouillé",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { open(kit, channelSettings(context)); }
                    });
        } else {
            kit.lockedRow(body, "Notification de lecture", "Disponible dès la première lecture", "");
        }
        kit.actionRow(body, "Autorisations de notification", "Autoriser ou couper les notifications de Melodix",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { open(kit, appSettings(context)); }
                });

        kit.section(body, "À venir");
        kit.pendingRow(body, "Affichage de la pochette dans la notification");
        kit.pendingRow(body, "Commandes multimédias dans la notification");
    }

    /** Android's own permission state for this app; true when the system does not say otherwise. */
    static boolean notificationsAllowed(Context context) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm == null || nm.areNotificationsEnabled();
    }

    static boolean channelExists(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false;
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm != null && nm.getNotificationChannel(PLAYBACK_CHANNEL) != null;
    }

    private static String channelState(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return "Non applicable à cette version d'Android";
        return channelExists(context) ? "Créée" : "Créée à la première lecture";
    }

    static Intent channelSettings(Context context) {
        return new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, PLAYBACK_CHANNEL);
    }

    static Intent appSettings(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
        }
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:" + context.getPackageName()));
    }

    /** Opens a system screen; when none can open, the user is told instead of nothing happening. */
    private static void open(SettingsKit kit, Intent intent) {
        try {
            kit.start(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(kit.context(), "Les réglages Android ne sont pas disponibles ici.", Toast.LENGTH_SHORT).show();
        }
    }
}
