package com.melodix.test;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Independent Settings probe: opens Settings through the production entry point
 * (onNativeSettingsClick) without any Home fixture, synthetic session or library state.
 * It asserts only what is observable without the web payload: the screen title, then
 * either the loading row or the bounded unavailable fallback. It does NOT assert the
 * Spotify settings rows (those arrive from the web shell and are not produced here).
 * Traces: MDXDIAG lines written by the production code are exported by the workflow.
 */
public final class SettingsIndependentInstrumentation extends Instrumentation {
    private static final String PACKAGE = "com.melodix.music.preview";
    private final AtomicReference<Activity> current = new AtomicReference<>();
    private String phase = "launch";
    private final Bundle outcome = new Bundle();

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        try {
            Intent launch = getTargetContext().getPackageManager().getLaunchIntentForPackage(PACKAGE);
            check(launch != null, "launch intent missing");
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            final Activity a = startActivitySync(launch);
            current.set(a);
            waitForIdleSync();
            phase = "open_settings";
            runOnMainSync(() -> {
                try {
                    a.getClass().getMethod("onNativeSettingsClick", View.class).invoke(a, new Object[]{null});
                } catch (Exception e) {
                    throw new AssertionError("onNativeSettingsClick unavailable: " + e);
                }
            });
            phase = "title_settings";
            check("Paramètres".equals(text("nativeScreenTitle")), "title is not Paramètres");
            // Production decides the path from the real session state (no simulated state here).
            // Unproven session: onNativeSettingsClick opens the limited Melodix settings by design.
            // Proven session (state 3): the Spotify settings load starts and shows loading, then fallback.
            int sessionState = gateState();
            outcome.putString("session_state", String.valueOf(sessionState));
            if (sessionState != 3) {
                phase = "limited_settings_by_design";
                SystemClock.sleep(300);
                check(findText(nativeRoot(), "Paramètres de Melodix") != null, "limited Melodix settings title missing");
                check(findText(nativeRoot(), "Se connecter à Spotify") != null, "limited login action missing");
                outcome.putString("settings_path", "limited");
            } else {
                phase = "loading_or_unavailable";
                // The loading row is shown first; the bounded fallback follows after the native deadline.
                SystemClock.sleep(300);
                String first = firstStatusText();
                check(first != null, "no Settings status row rendered (loading or fallback)");
                outcome.putString("settings_first_status", first);
                phase = "fallback_after_deadline";
                SystemClock.sleep(2800);
                String later = firstStatusText();
                check(later != null, "no Settings row after the native deadline");
                outcome.putString("settings_later_status", later);
                outcome.putString("settings_path", "spotify");
            }
            outcome.putString("overall", "passed");
        } catch (Throwable t) {
            outcome.putString("overall", "failed");
            outcome.putString("phase", phase);
            outcome.putString("error", t.getClass().getSimpleName());  // class name only: no message text is published
        } finally {
            finish("passed".equals(outcome.getString("overall")) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, outcome);
        }
    }

    private void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message + " (phase " + phase + ")");
    }

    private String text(String name) {
        Activity a = current.get();
        View v = a.findViewById(a.getResources().getIdentifier(name, "id", PACKAGE));
        return v instanceof TextView ? String.valueOf(((TextView) v).getText()) : "";
    }

    /** Production session state, read only (NativeSessionGate.state); never written by this probe. */
    private int gateState() throws Exception {
        Class<?> gate = getTargetContext().getClassLoader().loadClass("com.melodix.music.NativeSessionGate");
        return gate.getField("state").getInt(null);
    }

    private View nativeRoot() {
        Activity a = current.get();
        return a.findViewById(a.getResources().getIdentifier("nativeRoot", "id", PACKAGE));
    }

    /** First visible Settings status text (loading or fallback), or null. */
    private String firstStatusText() {
        Activity a = current.get();
        View root = a.findViewById(a.getResources().getIdentifier("nativeRoot", "id", PACKAGE));
        String[] candidates = {"Chargement des paramètres…", "Paramètres indisponibles"};
        for (String c : candidates) if (findText(root, c) != null) return c;
        return null;
    }

    private View findText(View root, String text) {
        if (root instanceof TextView && text.equals(((TextView) root).getText().toString())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findText(g.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
