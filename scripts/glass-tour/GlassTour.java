package com.melodix.glasstour;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Test-only tour of the Preview's native screens with synthetic rows, on an offline emulator (no account,
 * no network, no playback). Never part of a delivered APK. Each screen is fed through the activity's own
 * public entry points (the ones the shell's AndBridge calls end in), then captured. One screen failing does
 * not stop the others; the result line lists every screen as ok or failed with the cause.
 */
public final class GlassTour extends Instrumentation {
    private Activity activity;
    private final StringBuilder report = new StringBuilder();
    private static String rows(String section, String kind, int n) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 1; i <= n; i++) {
            if (i > 1) b.append(',');
            b.append("{\"title\":\"").append(kind).append(' ').append(i).append("\",\"subtitle\":\"Artiste exemple · ").append(i * 3)
             .append(" titres\",\"section\":\"").append(section).append("\",\"image\":\"\",\"uri\":\"spotify:").append(kind.equals("Titre") ? "track" : "playlist")
             .append(":fixture").append(i).append("\"}");
        }
        return b.append(']').toString();
    }
    private Object call(String method, Class<?>[] types, Object... args) throws Exception {
        Method m = activity.getClass().getMethod(method, types);
        try { return m.invoke(activity, args); }
        catch (java.lang.reflect.InvocationTargetException e) { throw new RuntimeException("call=" + method, e.getCause()); }
    }
    private void expected(String id) throws Exception {
        Field f = activity.getClass().getDeclaredField("nativeExpectedId"); f.setAccessible(true); f.set(activity, id);
    }
    private View find(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) { View r = find(g.getChildAt(i), text); if (r != null) return r; }
        }
        return null;
    }
    private interface Step { void run() throws Exception; }
    private void screen(final String name, final Step step) {
        final Throwable[] failure = {null};
        runOnMainSync(new Runnable() { public void run() { try { step.run(); } catch (Throwable t) { failure[0] = t; } } });
        waitForIdleSync();
        try { Thread.sleep(900); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        try {
            Bitmap shot = getUiAutomation().takeScreenshot();
            File dir = activity.getExternalFilesDir(null);
            FileOutputStream out = new FileOutputStream(new File(dir, "glass-tour-" + name + ".png"));
            try { shot.compress(Bitmap.CompressFormat.PNG, 100, out); } finally { out.close(); shot.recycle(); }
        } catch (Throwable t) { if (failure[0] == null) failure[0] = t; }
        report.append(name).append('=');
        if (failure[0] == null) report.append("ok");
        else for (Throwable t = failure[0]; t != null; t = t.getCause()) report.append(t.toString().replace(';', ',')).append(" <- ");
        report.append("; ");
    }
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Intent intent = new Intent().setClassName("com.melodix.music.preview", "com.melodix.music.MainActivity");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); activity = startActivitySync(intent); waitForIdleSync();
            final Class<?>[] s1 = {String.class}, s2 = {String.class, String.class};
            // As the web shell does on every Home visit: screen first, then its rows.
            final Step home = new Step() { public void run() throws Exception {
                expected(null); call("setNativeScreen", s1, "home");
                call("applyNativeUiData", s2, "home-greeting", "Bonsoir, Alex");
                call("applyNativeUiData", s2, "home", rows("Vos playlists", "Playlist", 6).replace("]", "") + "," +
                    rows("Sélections Spotify", "Mix", 6).substring(1));
            }};
            screen("home", new Step() { public void run() throws Exception {
                call("showNativeUi", new Class<?>[0]); home.run();
            }});
            screen("library", new Step() { public void run() throws Exception {
                expected(null); call("setNativeScreen", s1, "library");
                call("applyNativeUiData", s2, "library", rows("Playlists", "Playlist", 8));
            }});
            screen("playlist", new Step() { public void run() throws Exception {
                expected("spotify:playlist:fixture"); call("setNativeScreen", s1, "detail");
                call("renderNativeRows", s2, "Playlist exemple", rows("", "Titre", 12));
            }});
            screen("search", new Step() { public void run() throws Exception {
                expected(null); call("setNativeScreen", s1, "search");
                call("applyNativeUiData", s2, "search", rows("Titres", "Titre", 8));
            }});
            screen("settings", new Step() { public void run() throws Exception {
                expected(null); call("setNativeScreen", s1, "settings");
                call("renderNativeRows", s2, "Paramètres",
                    "[{\"section\":\"Lecture\",\"title\":\"Qualité audio\",\"subtitle\":\"Géré par Spotify\",\"uri\":\"\",\"settingValue\":\"Très élevée\"}," +
                    "{\"section\":\"Stockage\",\"title\":\"Synchroniser\",\"subtitle\":\"Actualiser la bibliothèque\",\"uri\":\"spotify:settings:resync\",\"settingValue\":\"Actualiser\"}]");
            }});
            final String player = "{\"track\":\"Titre exemple\",\"artist\":\"Artiste exemple\",\"previewPlaybackState\":\"paused\",\"playing\":false," +
                "\"previewPositionMs\":62000,\"previewDurationMs\":215000,\"previewProgressValid\":true,\"previewProgressSource\":\"range\",\"previewObservedAtMs\":";
            screen("mini-player", new Step() { public void run() throws Exception {
                // The real Home tab: back from Settings, Home rows redrawn from the native cache.
                call("onNativeHomeClick", new Class<?>[]{View.class}, activity.getWindow().getDecorView());
                if (find(activity.getWindow().getDecorView(), "Mix 1") == null) throw new AssertionError("Home rows not back after Settings");
                call("updateNativePlayer", s1, player + System.currentTimeMillis() + "}");
            }});
            screen("player", new Step() { public void run() throws Exception {
                View title = find(activity.getWindow().getDecorView(), "Titre exemple");
                if (title == null) throw new AssertionError("mini player title not shown");
                call("onNativePlayerExpandClick", new Class<?>[]{View.class}, title);
            }});
            result.putString("result", "GLASS_TOUR_DONE: " + report);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("result", "GLASS_TOUR_FAIL: " + e + " ; " + report);
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
