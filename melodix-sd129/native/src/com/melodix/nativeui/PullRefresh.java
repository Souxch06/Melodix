package com.melodix.nativeui;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ScrollView;

/** Pull-to-refresh around one ScrollView (no support library). The gesture rules are static and pure (see the JVM checks);
 *  the view only feeds them touch positions and draws a thin progress bar at the top. */
final class PullRefresh extends FrameLayout {
    static final int IDLE = 0, PULLING = 1, ARMED = 2, REFRESHING = 3;
    static final long MAX_REFRESH_MS = 6000; // the indicator never outlives this, whatever the screen reports

    /** Finger travel to bar travel: the content resists, half the finger distance, never past max. */
    static float resist(float raw, float max) { return Math.max(0f, Math.min(max, raw * 0.5f)); }

    /** idle -> pulling -> armed -> refreshing; releasing before armed goes back to idle; refreshing only leaves through done(). */
    static int next(int state, float pull, float threshold, boolean released) {
        if (state == REFRESHING) return REFRESHING;
        if (released) return state == ARMED ? REFRESHING : IDLE;
        return pull <= 0 ? IDLE : pull >= threshold ? ARMED : PULLING;
    }

    /** A pull may only start from a list that is at its top AND has stopped moving: a touch landing while the list is still
     *  flinging up to the top is the end of a scroll, not a refresh (it showed a green bar and re-ran the whole home read). */
    static boolean canStartPull(boolean atTop, long now, long lastScrollAt, long settleMs) { return atTop && now - lastScrollAt >= settleMs; }

    /** A drag that starts a pull: downward, past the touch slop, more vertical than horizontal. */
    static boolean startsPull(float dx, float dy, float slop) { return dy > slop && dy > Math.abs(dx); }

    private final ScrollView sv;
    private final View bar;
    private final Runnable onRefresh;
    private final float slop, threshold, max;
    private int state = IDLE;
    private boolean fromTop; // the touch began with the list at its top: a drag that starts scrolled never pulls
    private float downX, downY, startY;
    private long lastScrollAt;
    private final Runnable timeout = new Runnable() { @Override public void run() { done(); } };

    PullRefresh(Context c, ScrollView sv, int barColor, Runnable onRefresh) {
        super(c);
        this.sv = sv;
        this.onRefresh = onRefresh;
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() { @Override public void onScrollChange(View v, int x, int y, int ox, int oy) { lastScrollAt = android.os.SystemClock.uptimeMillis(); } });
        float d = c.getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        threshold = 64 * d;
        max = 96 * d;
        addView(sv, new FrameLayout.LayoutParams(-1, -1));
        bar = new View(c);
        bar.setBackgroundColor(barColor);
        bar.setAlpha(0f);
        addView(bar, new FrameLayout.LayoutParams(-1, Math.round(3 * d), android.view.Gravity.TOP));
    }

    int state() { return state; }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); fromTop = canStartPull(!sv.canScrollVertically(-1), android.os.SystemClock.uptimeMillis(), lastScrollAt, 250);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (state == IDLE && fromTop && startsPull(e.getX() - downX, e.getY() - downY, slop)) {
                    startY = e.getY(); // the pull counts from where the slop was crossed
                    return true;
                }
                return false;
            default: return false;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_MOVE) {
            float pull = resist(e.getY() - startY, max);
            state = next(state, pull, threshold, false);
            if (state != REFRESHING) { bar.setScaleX(Math.min(1f, pull / threshold)); bar.setAlpha(state == ARMED ? 1f : 0.6f); }
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            int was = state;
            state = a == MotionEvent.ACTION_CANCEL ? (state == REFRESHING ? REFRESHING : IDLE) : next(state, 0, threshold, true);
            if (state == REFRESHING && was != REFRESHING) {
                bar.setScaleX(1f); bar.setAlpha(1f);
                postDelayed(timeout, MAX_REFRESH_MS);
                onRefresh.run(); // once per pull: only the armed -> refreshing edge gets here
            } else if (state == IDLE) bar.setAlpha(0f);
        }
        return true;
    }

    /** The screen has its new data (or gave up): stops the indicator. Safe to call when nothing is refreshing. */
    void done() {
        removeCallbacks(timeout);
        if (state == REFRESHING) { state = IDLE; bar.animate().alpha(0f).setDuration(200).start(); }
    }
}
