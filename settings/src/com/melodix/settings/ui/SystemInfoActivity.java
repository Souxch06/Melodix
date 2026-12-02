package com.melodix.settings.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.melodix.settings.system.StorageInfo;

import java.io.File;

/** Stockage et diagnostic: cache with a confirmed clear, facts about this install, component state, and diagnostic tools. No tokens, no account data. */
public final class SystemInfoActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        build(new SettingsKit(new ActivityHost(this)));
    }

    /** The page content, shown in this activity or in the settings panel of the main screen. */
    static void build(final SettingsKit kit) {
        final Context context = kit.context();
        LinearLayout body = kit.open("Stockage et diagnostic", true);

        kit.section(body, "Stockage");
        final TextView cacheValue = kit.infoRow(body, "Cache temporaire", StorageInfo.format(StorageInfo.size(cacheDirs(context))));
        kit.note(body, "Fichiers temporaires : images et données de pages. Vider le cache ne supprime ni vos playlists, ni votre connexion, ni vos réglages.");
        kit.actionRow(body, "Vider le cache", "Demande une confirmation avant de supprimer", new View.OnClickListener() {
            @Override public void onClick(View v) { confirmClear(context, cacheValue); }
        });

        kit.section(body, "Application");
        kit.infoRow(body, "Version", version(context));
        kit.infoRow(body, "Identifiant", context.getPackageName());
        kit.infoRow(body, "Android", "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        kit.infoRow(body, "Appareil", Build.MANUFACTURER + " " + Build.MODEL);
        kit.infoRow(body, "Pochettes chargées", covers());

        kit.section(body, "État des composants");
        kit.infoRow(body, "Réglages Melodix", present("com.melodix.settings.prefs.Preferences"));
        kit.infoRow(body, "Bibliothèque", present("com.melodix.library.Library"));
        kit.infoRow(body, "Passerelle", present("com.melodix.bridge.NativeHooks"));

        kit.section(body, "Outils de diagnostic");
        kit.actionRow(body, "Historique des événements", "Journal local des actions et des erreurs", new View.OnClickListener() {
            @Override public void onClick(View v) { kit.start(new Intent(context, EventsActivity.class)); }
        });
        // Test build only: the player demo screen (real player layout, demo values) when this APK declares it.
        final Intent demo = new Intent().setClassName(context.getPackageName(), "com.melodix.music.PlayerPreviewActivity");
        if (context.getPackageName().endsWith(".s24test") && context.getPackageManager().resolveActivity(demo, 0) != null) {
            kit.actionRow(body, "Aperçu du lecteur (démonstration)", "Données fictives, version de test uniquement", new View.OnClickListener() {
                @Override public void onClick(View v) { kit.start(demo); }
            });
        }
    }

    private static File[] cacheDirs(Context context) {
        File ext = context.getExternalCacheDir();
        return ext == null ? new File[]{context.getCacheDir()} : new File[]{context.getCacheDir(), ext};
    }

    private static void confirmClear(final Context context, final TextView cacheValue) {
        new AlertDialog.Builder(context)
            .setTitle("Vider le cache ?")
            .setMessage("Les fichiers temporaires seront supprimés (" + cacheValue.getText() + "). Vos playlists, votre connexion et vos réglages ne sont pas concernés.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Vider", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    long freed = StorageInfo.clear(cacheDirs(context));
                    cacheValue.setText(StorageInfo.format(StorageInfo.size(cacheDirs(context))));
                    android.widget.Toast.makeText(context, StorageInfo.format(freed) + " libérés", android.widget.Toast.LENGTH_SHORT).show();
                }
            }).show();
    }

    private static String version(Context context) {
        try {
            PackageInfo p = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
            return p.versionName + " (" + code + ")";
        } catch (Exception e) { return "inconnue"; }
    }

    /** Cover loading counters kept by the shell (loaded, failed, retried); read by name so this module needs no link to the app. */
    private static String covers() {
        try { return (String) Class.forName("com.melodix.music.CoverLoadWatch").getMethod("summary").invoke(null); }
        catch (Throwable t) { return "indisponible"; }
    }

    private static String present(String cls) {
        try { Class.forName(cls); return "Chargé"; } catch (Throwable t) { return "Absent"; }
    }
}
