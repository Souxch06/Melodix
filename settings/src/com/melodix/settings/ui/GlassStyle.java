package com.melodix.settings.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Preferences;

/** Colours for the new screens, read from the saved appearance preferences each time a screen opens. */
public final class GlassStyle {
    public final boolean dark;
    public final int accent, background, panel, text, subtext;
    public final boolean reduceMotion;
    /** Surface look chosen in Appearance (glass, matte, outline). */
    public final String surface;

    public GlassStyle(Context c) {
        Preferences p = new Preferences(new AndroidPrefStore(c));
        String theme = p.get(Appearance.THEME);
        boolean systemDark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        dark = theme.equals("dark") || (theme.equals("system") && systemDark);
        accent = Color.parseColor(p.get(Appearance.ACCENT));
        int alpha = Math.round(p.get(Appearance.PANEL_OPACITY) * 255f / 100f);
        // Glass intensity tints the panel with the accent: 0 = neutral glass, 100 = strongly tinted.
        float tint = p.get(Appearance.GLASS_INTENSITY) / 100f * 0.35f;
        // Neutral glass (no violet base): the accent alone tints the panels.
        int base = dark ? Color.rgb(36, 36, 38) : Color.rgb(245, 245, 246);
        panel = Color.argb(alpha, mix(Color.red(base), Color.red(accent), tint), mix(Color.green(base), Color.green(accent), tint), mix(Color.blue(base), Color.blue(accent), tint));
        background = dark ? Color.rgb(12, 12, 13) : Color.rgb(232, 232, 234);
        text = dark ? Color.WHITE : Color.rgb(24, 24, 26);
        subtext = dark ? Color.rgb(179, 179, 179) : Color.rgb(92, 92, 96);
        reduceMotion = p.get(Appearance.REDUCE_MOTION);
        surface = p.get(Appearance.SURFACE);
    }

    public GradientDrawable panelDrawable(float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        String look = surface;
        if ("outline".equals(look)) { g.setColor(0x00000000); g.setStroke(Math.max(1, Math.round(radiusPx / 10f)), dark ? 0x5cffffff : 0x3d000000); g.setCornerRadius(radiusPx); return g; }
        g.setColor("matte".equals(look) ? (dark ? 0xff1f1f23 : 0xfff2f2f4) : panel);
        g.setCornerRadius(radiusPx);
        // Hairline edge, as on the app's glass surfaces.
        g.setStroke(Math.max(1, Math.round(radiusPx / 20f)), dark ? 0x2effffff : 0x1f000000);
        return g;
    }

    private static int mix(int a, int b, float t) { return Math.round(a + (b - a) * t); }
}
