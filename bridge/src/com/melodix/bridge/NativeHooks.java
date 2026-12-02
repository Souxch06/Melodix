package com.melodix.bridge;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.melodix.library.Library;
import com.melodix.settings.events.EventCategory;
import com.melodix.settings.events.EventLog;
import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Preferences;

/**
 * The only entry points the existing app calls (one line each, added to AndBridge at build time).
 * Every method swallows its own failures: the original AndBridge code always runs as before.
 */
public final class NativeHooks {
    public static final String LIKED_URI = "spotify:collection:tracks";

    private static final Object LOCK = new Object();
    private static final Library LIBRARY = new Library();
    private static volatile BridgeRouter router;
    private static volatile EventLog events;

    private NativeHooks() { }

    /** Called from AndBridge's constructor. */
    public static void init(Context context) {
        try {
            if (router != null || context == null) return;
            StartupTrace.stage("nativehooks-init");
            synchronized (LOCK) {
                if (router != null) return;
                AndroidPrefStore store = new AndroidPrefStore(context);
                Preferences prefs = new Preferences(store);
                prefs.migrate();
                EventLog log = new EventLog(store, new EventLog.Clock() {
                    @Override public long now() { return System.currentTimeMillis(); }
                });
                events = log;
                router = new BridgeRouter(LIBRARY, prefs, log);
            }
            StartupTrace.stage("nativehooks-ready");
        } catch (Throwable error) {
            StartupTrace.record(error); // diagnostic only: the cause must reach the report, not vanish
            // Never break the bridge.
        }
    }

    /** Called at the start of AndBridge.onMediaItemsLoaded(uri, json), with the same arguments. */
    public static void onMediaItemsLoaded(String uri, String json) {
        try {
            BridgeRouter r = router;
            if (r == null || uri == null || json == null) return;
            if (!uri.startsWith("spotify:playlist:") && !uri.startsWith("spotify:album:") && !uri.equals(LIKED_URI)) return;
            String reply = r.handle("{\"v\":1,\"id\":0,\"op\":\"library.playlist\",\"data\":{\"uri\":" + JsonOut.str(uri)
                    + ",\"rows\":" + JsonOut.str(json) + "}}");
            if (reply.contains("\"ok\":true")) {
                if (uri.equals(LIKED_URI)) LIBRARY.markLikedFromPlaylist(LIKED_URI);
            } else {
                EventLog log = events;
                if (log != null) log.add(EventCategory.LIBRARY, "Liste de titres illisible, bibliothèque non mise à jour", false, "library-unreadable");
            }
        } catch (Throwable ignored) {
            // Never break the bridge.
        }
    }

    /**
     * Called right after SettingsActivity.setContentView: adds a Glass bar with Library, Appearance and History.
     * The existing settings stay as they are; the bar sits at the bottom and the list keeps room above it.
     */
    public static void attachSettingsEntries(final Activity activity) {
        try {
            init(activity);
            View content = activity.findViewById(android.R.id.content);
            if (!(content instanceof FrameLayout)) return;
            FrameLayout frame = (FrameLayout) content;
            float d = activity.getResources().getDisplayMetrics().density;
            int height = Math.round(56 * d);
            LinearLayout bar = new LinearLayout(activity);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBackgroundDrawable(new com.melodix.settings.ui.GlassStyle(activity).panelDrawable(14 * d));
            String[] names = {"Bibliothèque", "Apparence", "Historique"};
            final String[] screens = {"com.melodix.settings.ui.LibraryActivity", "com.melodix.settings.ui.AppearanceActivity", "com.melodix.settings.ui.EventsActivity"};
            for (int i = 0; i < names.length; i++) {
                final String target = screens[i];
                Button b = new Button(activity);
                b.setText(names[i]);
                b.setAllCaps(false);
                b.setContentDescription("Ouvrir " + names[i]);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try { activity.startActivity(new Intent().setClassName(activity, target)); } catch (Throwable ignored) { }
                    }
                });
                bar.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            }
            if (frame.getChildCount() > 0) {
                View settings = frame.getChildAt(0);
                settings.setPadding(settings.getPaddingLeft(), settings.getPaddingTop(), settings.getPaddingRight(), settings.getPaddingBottom() + height);
            }
            frame.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.BOTTOM));
        } catch (Throwable ignored) {
            // Never break the settings screen.
        }
    }

    /**
     * Called from the Settings screen's "Apparence" row (through AndBridge.openAppearance): opens the Appearance screen.
     * Posted to the main thread because JavaScript interface calls arrive on a background thread.
     */
    public static void openAppearance(final android.content.Context context) {
        if (context == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try {
                    Intent i = new Intent().setClassName(context, "com.melodix.settings.ui.AppearanceActivity");
                    if (!(context instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(i);
                } catch (Throwable ignored) {
                    // Never break Settings: the row simply does nothing if the screen cannot open.
                }
            }
        });
    }

    /** Called from the Settings row "Réglages Melodix" (through AndBridge.openSettingsHub): opens the settings hub. */
    public static void openSettingsHub(final android.content.Context context) {
        openPage(context, com.melodix.settings.ui.SettingsHubActivity.class);
    }

    /**
     * Called from a category row of the Paramètres list (through AndBridge.openSettingsPage): opens that category.
     * The name must be one of the known pages; anything else opens nothing, so the page is never chosen by arbitrary text.
     */
    public static void openSettingsPage(final android.content.Context context, final String page) {
        Class<?> target = pageClass(page);
        if (target != null) openPage(context, target);
    }

    /**
     * The category rows of the main Paramètres list, as the shell reads them (a JSON array of rows). The page names are the
     * ones pageClass accepts; a tap on a row calls openSettingsPage with the name. Never throws: an empty list leaves the
     * shell with its single "Réglages Melodix" row.
     */
    public static String settingsPages() {
        try {
            org.json.JSONArray rows = new org.json.JSONArray();
            pageRow(rows, "Personnaliser", "Apparence", "Thème, couleur d\u2019accent, surfaces, arrondis", "appearance");
            pageRow(rows, "Personnaliser", "Interface", "Navigation, mini-lecteur, animations", "interface");
            pageRow(rows, "Musique", "Lecture", "Progression, commandes, veille", "playback");
            pageRow(rows, "Musique", "Biblioth\u00e8que", "Tri des listes et favoris", "library");
            pageRow(rows, "Musique", "Notifications", "Commandes et pochettes", "notifications");
            pageRow(rows, "Syst\u00e8me", "Stockage et diagnostic", "Cache, informations, \u00e9tat des composants", "storage");
            pageRow(rows, "Syst\u00e8me", "Tous les r\u00e9glages Melodix", "Vue d\u2019ensemble, compte Spotify et r\u00e9glages avanc\u00e9s", "hub");
            return rows.toString();
        } catch (Throwable e) {
            return "[]";
        }
    }

    private static void pageRow(org.json.JSONArray rows, String section, String title, String subtitle, String page) throws org.json.JSONException {
        org.json.JSONObject row = new org.json.JSONObject();
        row.put("section", section);
        row.put("title", title);
        row.put("subtitle", subtitle);
        row.put("image", "");
        row.put("uri", "spotify:settings:melodix-page-" + page);
        row.put("settingValue", "Ouvrir");
        rows.put(row);
    }

    /** The settings page for a category name, or null for a name that is not one of them. */
    static Class<?> pageClass(String page) {
        if (page == null) return null;
        if (page.equals("hub")) return com.melodix.settings.ui.SettingsHubActivity.class;
        if (page.equals("appearance")) return com.melodix.settings.ui.AppearanceActivity.class;
        if (page.equals("interface")) return com.melodix.settings.ui.BehaviourActivity.class;
        if (page.equals("playback")) return com.melodix.settings.ui.PlaybackSettingsActivity.class;
        if (page.equals("library")) return com.melodix.settings.ui.LibrarySettingsActivity.class;
        if (page.equals("notifications")) return com.melodix.settings.ui.NotificationsSettingsActivity.class;
        if (page.equals("storage")) return com.melodix.settings.ui.SystemInfoActivity.class;
        if (page.equals("account")) return com.melodix.settings.ui.SpotifyAccountActivity.class;
        return null;
    }

    /** Posted to the main thread because JavaScript interface calls arrive on a background thread. */
    private static void openPage(final android.content.Context context, final Class<?> target) {
        if (context == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try {
                    // In the main screen the settings open as a panel over the content; the mini-player and navigation stay.
                    if (context instanceof Activity && openSettingsPanel((Activity) context, target)) return;
                    Intent i = new Intent().setClassName(context, target.getName());
                    if (!(context instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(i);
                } catch (Throwable ignored) {
                    // The row does nothing if the page cannot open; Settings itself is unaffected.
                }
            }
        });
    }

    /** One settings panel per main activity; weak keys, so a destroyed activity takes its panel with it. */
    private static final java.util.Map<Activity, com.melodix.settings.ui.SettingsPanel> PANELS =
            new java.util.WeakHashMap<Activity, com.melodix.settings.ui.SettingsPanel>();

    /** Opens Melodix settings over the content area of the main screen. False when that area cannot be found. */
    static boolean openSettingsPanel(Activity activity) {
        return openSettingsPanel(activity, com.melodix.settings.ui.SettingsHubActivity.class);
    }

    /** The same, starting on the given page. */
    static boolean openSettingsPanel(Activity activity, Class<?> page) {
        int id = activity.getResources().getIdentifier("nativeContent", "id", activity.getPackageName());
        View content = id == 0 ? null : activity.findViewById(id);
        if (content == null || !(content.getParent() instanceof android.view.ViewGroup)) return false;
        com.melodix.settings.ui.SettingsPanel panel = PANELS.get(activity);
        if (panel == null) {
            panel = new com.melodix.settings.ui.SettingsPanel(activity);
            PANELS.put(activity, panel);
        }
        if (!panel.isOpen()) {
            panel.open((android.view.ViewGroup) content.getParent(), content, page, null);
        }
        return true;
    }

    /** Called from the main activity's back handling: true when an open settings panel consumed the press. */
    public static boolean handleBack(Activity activity) {
        com.melodix.settings.ui.SettingsPanel panel = PANELS.get(activity);
        return panel != null && panel.handleBack();
    }

    /** For the native screens and tests: the library built so far. */
    public static Library library() { return LIBRARY; }

    public static EventLog events() { return events; }
}
