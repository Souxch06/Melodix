package com.melodix.settings.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Pref;
import com.melodix.settings.prefs.Preferences;

import java.util.Locale;

/**
 * Structure shared by every settings page: a top bar with a back control, grouped sections, rows with an optional icon,
 * a trailing control and a subtitle, and hairline separators. A page only describes its rows. Rows that have no backing
 * preference are shown as unavailable and are never interactive, so no option pretends to work.
 */
final class SettingsKit {
    static final String UNAVAILABLE = "Non disponible dans cette version";

    private final SettingsHost host;
    private final Context context;
    private final GlassStyle style;
    private final Preferences prefs;
    private final float density;
    /** True on pages whose choices change the whole look: the page is rebuilt so every colour updates at once. */
    private boolean reapply;

    SettingsKit(SettingsHost host) {
        this.host = host;
        this.context = host.context();
        this.style = new GlassStyle(context);
        this.prefs = new Preferences(new AndroidPrefStore(context));
        prefs.migrate();
        this.density = context.getResources().getDisplayMetrics().density;
    }

    GlassStyle style() { return style; }

    /** Context of the host: the activity for a settings screen, the main activity for the panel. */
    Context context() { return context; }

    /** Starts another screen of the application. */
    void start(android.content.Intent intent) { host.start(intent); }

    /** Rebuilds the current page. */
    void reload() { host.reload(); }

    Preferences prefs() { return prefs; }

    /** Restores the appearance defaults (accent, Glass, surfaces, theme) and rebuilds the page. */
    void resetAppearance() {
        prefs.resetAppearance();
        host.reload();
    }

    void reapplyOnChange() { reapply = true; }

    /** Builds the page (top bar, scrolling body with window insets) and shows it. Returns the body to add sections to. */
    LinearLayout open(String title, boolean showBack) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(style.background);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets in) {
                v.setPadding(0, in.getSystemWindowInsetTop(), 0, 0);
                return in;
            }
        });

        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(dp(56));
        bar.setPadding(dp(4), 0, dp(16), 0);
        if (showBack) {
            LinearLayout back = new LinearLayout(context);
            back.setGravity(Gravity.CENTER);
            back.setContentDescription("Retour");
            back.setClickable(true);
            back.setFocusable(true);
            back.setBackground(ripple());
            back.addView(new SettingsIcon(context, SettingsIcon.BACK, style.text), new LinearLayout.LayoutParams(dp(24), dp(24)));
            back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { host.back(); } });
            bar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else {
            bar.setPadding(dp(16), 0, dp(16), 0);
        }
        TextView heading = text(title, 22, style.text);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setContentDescription(title);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, -2, 1f);
        hp.leftMargin = showBack ? dp(4) : 0;
        bar.addView(heading, hp);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        root.addView(hairline(), new LinearLayout.LayoutParams(-1, dp(1)));

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(4), dp(16), dp(40));
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        host.show(root);
        return body;
    }

    /**
     * The card of the current section. Rows added after it are placed inside it, until the next section. The card joins the
     * page with its first row, so a section whose content goes to the page directly leaves no empty card behind, and its
     * dividers are drawn between rows only: none under the last one.
     */
    private LinearLayout group;
    private LinearLayout groupBody;

    void section(LinearLayout body, String label) {
        TextView t = text(label.toUpperCase(Locale.FRENCH), 12, style.subtext);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(4), dp(24), 0, dp(8));
        body.addView(t, new LinearLayout.LayoutParams(-1, -2));
        group = new LinearLayout(context);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setPadding(dp(8), dp(4), dp(8), dp(8));
        group.setBackground(style.panelDrawable(dp(18)));
        group.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        group.setDividerDrawable(divider());
        groupBody = body;
    }

    /** Where the next row goes: the card of the section (attached on its first row), or the page itself. */
    private LinearLayout target(LinearLayout body) {
        if (group != null && groupBody == body) {
            if (group.getParent() == null) body.addView(group, new LinearLayout.LayoutParams(-1, -2));
            return group;
        }
        return body;
    }

    /** The hairline between two rows of a card, inset from the card edges. */
    private android.graphics.drawable.Drawable divider() {
        android.graphics.drawable.GradientDrawable line = new android.graphics.drawable.GradientDrawable();
        line.setColor(style.dark ? 0x14ffffff : 0x14000000);
        line.setSize(1, dp(1));
        return new android.graphics.drawable.InsetDrawable(line, dp(8), 0, dp(8), 0);
    }

    /** A line of small text under the last card of a page: it ends the card instead of sitting inside it. */
    void caption(LinearLayout body, String message) {
        group = null;
        groupBody = null;
        TextView t = text(message, 13, style.subtext);
        t.setPadding(dp(4), dp(12), dp(4), dp(8));
        body.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Puts a ready-made block into the card of the current section. */
    void addToCard(LinearLayout body, View v) {
        add(body, v);
    }

    void note(LinearLayout body, String message) {
        TextView t = text(message, 13, style.subtext);
        t.setPadding(dp(4), dp(4), dp(4), dp(8));
        add(body, t);
    }

    /** A plain row: optional icon, title and subtitle, and an optional trailing view. */
    private LinearLayout row(int icon, String title, String subtitle, View trailing, boolean enabled) {
        LinearLayout r = new LinearLayout(context);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(60));
        r.setPadding(dp(4), dp(8), dp(4), dp(8));
        if (icon >= 0) {
            r.addView(new SettingsIcon(context, icon, enabled ? style.text : style.subtext), new LinearLayout.LayoutParams(dp(24), dp(24)));
        }
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 16, enabled ? style.text : style.subtext);
        column.addView(t);
        if (subtitle != null) {
            TextView s = text(subtitle, 13, style.subtext);
            s.setPadding(0, dp(2), 0, 0);
            column.addView(s);
        }
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
        cp.leftMargin = icon >= 0 ? dp(16) : 0;
        r.addView(column, cp);
        if (trailing != null) {
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
            tp.leftMargin = dp(12);
            r.addView(trailing, tp);
        }
        return r;
    }

    /**
     * Every child of a page body is full width. A vertical LinearLayout gives a child added without parameters a
     * WRAP_CONTENT width, which collapses a weighted text column to nothing: only the icon of a row would be visible.
     */
    private void add(LinearLayout body, View v) {
        target(body).addView(v, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Switches take the accent when on, a neutral track when off; the thumb stays white in both states. */
    private void styleSwitch(Switch sw) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new android.content.res.ColorStateList(states, new int[]{0xffffffff, 0xffffffff}));
        sw.setTrackTintList(new android.content.res.ColorStateList(states,
                new int[]{style.accent, style.dark ? 0x40ffffff : 0x33000000}));
    }

    /** A hairline has a fixed 1 dp height: a plain View in a WRAP_CONTENT column would take all the space left. */
    private void addHairline(LinearLayout body) {
        LinearLayout t = target(body);
        if (t == group) return;   // a card draws its own dividers, between rows only
        t.addView(hairline(), new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private void addRow(LinearLayout body, View row) {
        add(body, row);
        addHairline(body);
    }

    /** Opens another settings page or screen when the row is tapped. */
    void navRow(LinearLayout body, int icon, String title, String subtitle, final Class<?> target) {
        LinearLayout r = row(icon, title, subtitle, new SettingsIcon(context, SettingsIcon.CHEVRON, style.subtext), true);
        r.setClickable(true);
        r.setFocusable(true);
        r.setBackground(ripple());
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.push(target); }
        });
        addRow(body, r);
    }

    /** Opens an arbitrary action (for example a confirmation dialog) when tapped. */
    void actionRow(LinearLayout body, String title, String subtitle, View.OnClickListener action) {
        LinearLayout r = row(-1, title, subtitle, new SettingsIcon(context, SettingsIcon.CHEVRON, style.subtext), true);
        r.setClickable(true);
        r.setFocusable(true);
        r.setBackground(ripple());
        r.setOnClickListener(action);
        addRow(body, r);
    }

    /** Read-only information; returns the value view so the page can refresh it. */
    TextView infoRow(LinearLayout body, String title, String value) {
        TextView v = text(value, 14, style.subtext);
        v.setGravity(Gravity.END);
        LinearLayout r = row(-1, title, null, v, true);
        addRow(body, r);
        return v;
    }

    /** A setting that does not exist yet: shown with its name, disabled, and labelled as unavailable. */
    void pendingRow(LinearLayout body, String title) {
        LinearLayout r = row(-1, title, UNAVAILABLE, null, false);
        r.setAlpha(0.6f);
        addRow(body, r);
    }

    void switchRow(LinearLayout body, String title, String subtitle, final Pref<Boolean> pref) {
        final Switch sw = new Switch(context);
        sw.setChecked(prefs.get(pref));
        sw.setContentDescription(title);
        styleSwitch(sw);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) { save(pref, String.valueOf(on)); }
        });
        // The whole row is the control (the switch itself is only 27 dp high): one tap anywhere on it, one event.
        sw.setClickable(false);
        LinearLayout r = row(-1, title, subtitle, sw, true);
        r.setClickable(true);
        r.setFocusable(true);
        r.setBackground(ripple());
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.toggle(); }
        });
        addRow(body, r);
    }

    /** A segmented choice: one of several named options, saved immediately. */
    void choiceRow(LinearLayout body, String title, String subtitle, final Pref<String> pref, final String[] ids, final String[] names) {
        LinearLayout r = row(-1, title, subtitle, null, true);
        final TextView[] items = new TextView[ids.length];
        LinearLayout seg = new LinearLayout(context);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        seg.setBackground(style.panelDrawable(dp(12)));
        for (int i = 0; i < ids.length; i++) {
            final int index = i;
            TextView t = text(names[i], 14, style.subtext);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(48));   // a touch target is at least 48 dp
            t.setClickable(true);
            t.setFocusable(true);
            t.setContentDescription(title + " : " + names[i]);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    save(pref, ids[index]);
                    if (reapply) { host.reload(); } else { paintSegments(items, ids, ids[index]); }
                }
            });
            items[i] = t;
            seg.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        paintSegments(items, ids, prefs.get(pref));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.bottomMargin = dp(8);
        LinearLayout unit = new LinearLayout(context);   // the title and its control are one block: no divider between them
        unit.setOrientation(LinearLayout.VERTICAL);
        unit.addView(r, new LinearLayout.LayoutParams(-1, -2));
        unit.addView(seg, sp);
        add(body, unit);
        addHairline(body);
    }

    private void paintSegments(TextView[] items, String[] ids, String selected) {
        for (int i = 0; i < items.length; i++) {
            boolean on = ids[i].equals(selected);
            if (on) {
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(dp(9));
                g.setColor((0x33 << 24) | (style.accent & 0xffffff));
                items[i].setBackground(g);
                items[i].setTextColor(style.text);
                items[i].setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                items[i].setBackground(null);
                items[i].setTextColor(style.subtext);
                items[i].setTypeface(Typeface.DEFAULT);
            }
            items[i].setSelected(on);
        }
    }

    /** A numeric setting with a slider; the value is shown on the right and saved as the user moves the thumb. */
    void sliderRow(LinearLayout body, String title, String subtitle, final Pref<Integer> pref) {
        final TextView value = text(prefs.get(pref) + " %", 14, style.subtext);
        value.setGravity(Gravity.END);
        LinearLayout head = row(-1, title, subtitle, value, true);
        SeekBar seek = new SeekBar(context);
        seek.setMax(pref.max - pref.min);
        seek.setProgress(prefs.get(pref) - pref.min);
        seek.setContentDescription(title);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                int v = p + pref.min;
                if (save(pref, String.valueOf(v))) value.setText(v + " %");
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { if (reapply) host.reload(); }
        });
        LinearLayout unit = new LinearLayout(context);   // the title and its slider are one block
        unit.setOrientation(LinearLayout.VERTICAL);
        unit.addView(head, new LinearLayout.LayoutParams(-1, -2));
        unit.addView(seek, new LinearLayout.LayoutParams(-1, -2));
        add(body, unit);
        addHairline(body);
    }

    /** Accent colour choice: swatches, the selected one ringed. Saved immediately. */
    void accentRow(LinearLayout body, final Pref<String> pref, final String[] hexes, final String[] names) {
        LinearLayout head = row(-1, "Couleur d'accent", names.length + " couleurs", null, true);
        // A grid of 4 columns: a single row of eight overflows a small screen. Each cell is a 48 dp touch target
        // that holds a 32 dp swatch, so the swatch looks the same and is easier to hit.
        final int columns = 4;
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        String current = prefs.get(pref);
        LinearLayout line = null;
        for (int i = 0; i < hexes.length; i++) {
            final int index = i;
            if (i % columns == 0) {
                line = new LinearLayout(context);
                line.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(line, new LinearLayout.LayoutParams(-1, -2));
            }
            FrameLayout cell = new FrameLayout(context);
            cell.setContentDescription(names[i]);
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setBackground(ripple());
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    save(pref, hexes[index]);
                    host.reload();
                }
            });
            View dot = new View(context);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(Color.parseColor(hexes[i]));
            if (hexes[i].equalsIgnoreCase(current)) g.setStroke(dp(2), style.text);
            dot.setBackground(g);
            cell.addView(dot, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
            line.addView(cell, new LinearLayout.LayoutParams(0, dp(48), 1f));
        }
        LinearLayout unit = new LinearLayout(context);   // the title and its swatches are one block
        unit.setOrientation(LinearLayout.VERTICAL);
        unit.addView(head, new LinearLayout.LayoutParams(-1, -2));
        unit.addView(grid, new LinearLayout.LayoutParams(-1, -2));
        add(body, unit);
        addHairline(body);
    }

    /**
     * A switch that is not a Melodix preference: its state comes from elsewhere (the Spotify shell) and is passed in.
     * The listener is called for the user's tap only; the state is updated when the source answers.
     */
    void toggleRow(LinearLayout body, String title, String subtitle, boolean on, final View.OnClickListener tapped) {
        Switch sw = new Switch(context);
        sw.setChecked(on);
        sw.setContentDescription(title);
        styleSwitch(sw);
        sw.setClickable(false);   // the whole row is the control: one tap, one event
        LinearLayout r = row(-1, title, subtitle, sw, true);
        r.setClickable(true);
        r.setFocusable(true);
        r.setBackground(ripple());
        r.setOnClickListener(tapped);
        addRow(body, r);
    }

    /** A row whose source does not provide it yet: shown with its value, dimmed, and never tappable. */
    void lockedRow(LinearLayout body, String title, String subtitle, String value) {
        TextView v = text(value, 14, style.subtext);
        v.setGravity(Gravity.END);
        LinearLayout r = row(-1, title, subtitle, v, false);
        r.setAlpha(0.6f);
        addRow(body, r);
    }

    /** A row that shows a value (for example the audio quality) and runs an action when tapped. */
    void valueRow(LinearLayout body, String title, String subtitle, String value, View.OnClickListener tapped) {
        TextView v = text(value, 14, style.subtext);
        v.setGravity(Gravity.END);
        LinearLayout r = row(-1, title, subtitle, v, true);
        r.setClickable(true);
        r.setFocusable(true);
        r.setBackground(ripple());
        r.setOnClickListener(tapped);
        addRow(body, r);
    }

    <T> boolean save(Pref<T> pref, String raw) {
        return prefs.set(pref, raw);
    }

    private View hairline() {
        View v = new View(context);
        v.setBackgroundColor(style.dark ? 0x14ffffff : 0x14000000);
        return v;
    }

    private android.graphics.drawable.Drawable ripple() {
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(style.dark ? 0x22ffffff : 0x18000000), null, null);
    }

    TextView text(String s, int sp, int color) {
        TextView t = new TextView(context);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    int dp(int v) { return Math.round(v * density); }

}
