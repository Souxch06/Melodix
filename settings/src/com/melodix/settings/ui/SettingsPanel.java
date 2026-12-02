package com.melodix.settings.ui;

import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Settings shown inside the main screen. The panel is one child added to the main content container, placed just above
 * the content: the mini-player and the navigation bar, which belong to the main screen, stay in place and keep their
 * state. Opening pushes a page; back pops a page and, from the first page, closes the panel. Closing removes exactly
 * the view that was added, so the main screen is left as it was.
 */
public final class SettingsPanel implements SettingsHost {
    private final Activity activity;
    private final FrameLayout panel;
    private final Deque<Class<?>> pages = new ArrayDeque<Class<?>>();
    private ViewGroup parent;
    private Runnable onClose;

    public SettingsPanel(Activity activity) {
        this.activity = activity;
        this.panel = new FrameLayout(activity);
        this.panel.setClickable(true);   // swallows touches so they do not reach the content underneath
        this.panel.setFocusable(true);
    }

    public boolean isOpen() { return parent != null; }

    /** Opens the panel above {@code content}, inside {@code container}, on the given root page. */
    public void open(ViewGroup container, View content, Class<?> rootPage, Runnable closed) {
        if (parent != null) throw new IllegalStateException("settings panel already open");
        parent = container;
        onClose = closed;
        pages.clear();
        int index = container.indexOfChild(content) + 1;
        // The panel takes exactly the place of the content it covers: same size rules, so the bars below keep their room.
        container.addView(panel, index, placeLike(container, content));
        animateIn();
        push(rootPage);
    }

    /** Leaves the current page. Returns true when the back press was consumed by the panel. */
    public boolean handleBack() {
        if (parent == null) return false;
        back();
        return true;
    }

    /** Removes the panel and every page in it; the main screen is left exactly as it was before opening. */
    public void close() {
        if (parent == null) return;
        ViewGroup container = parent;
        parent = null;
        pages.clear();
        panel.removeAllViews();
        container.removeView(panel);
        Runnable done = onClose;
        onClose = null;
        if (done != null) done.run();
    }

    @Override public Context context() { return activity; }

    @Override public void show(View page) {
        panel.removeAllViews();
        panel.addView(page, new FrameLayout.LayoutParams(-1, -1));
        // each page fades in (moving between pages stays discreet); no animation when the user reduces motion
        if (!reduceMotion()) {
            page.setAlpha(0f);
            page.animate().alpha(1f).setDuration(180).start();
        }
    }

    @Override public void push(Class<?> page) {
        pages.push(page);
        build(page);
    }

    @Override public boolean back() {
        if (pages.size() > 1) {
            pages.pop();
            build(pages.peek());
            return true;
        }
        close();
        return false;
    }

    @Override public void reload() {
        if (!pages.isEmpty()) build(pages.peek());
    }

    /** Other screens (the event journal, the test player demo) still open as activities. */
    @Override public void start(Intent intent) { activity.startActivity(intent); }

    private void build(Class<?> page) {
        SettingsPages.build(page, new SettingsKit(this));
    }

    private void animateIn() {
        if (reduceMotion()) return;
        panel.setAlpha(0f);
        panel.setTranslationY(panel.getResources().getDisplayMetrics().density * 24);
        panel.animate().alpha(1f).translationY(0f).setDuration(220).start();
    }

    private static ViewGroup.LayoutParams placeLike(ViewGroup container, View content) {
        ViewGroup.LayoutParams lp = content.getLayoutParams();
        if (container instanceof LinearLayout && lp instanceof LinearLayout.LayoutParams) {
            return new LinearLayout.LayoutParams((LinearLayout.LayoutParams) lp);
        }
        if (lp != null) return new FrameLayout.LayoutParams(lp);
        return new FrameLayout.LayoutParams(-1, -1);
    }

    private boolean reduceMotion() {
        return new GlassStyle(activity).reduceMotion
                || (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled());
    }
}
