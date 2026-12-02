import android.app.Activity;
import android.graphics.Color;

import com.melodix.settings.prefs.AndroidPrefStore;
import com.melodix.settings.prefs.Appearance;
import com.melodix.settings.prefs.Preferences;
import com.melodix.settings.ui.GlassStyle;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertTrue;

/**
 * Text contrast of the settings screens for every combination the user can choose (theme x accent x glass intensity x
 * panel opacity x surface), against the surface that really sits behind the text. WCAG 2 AA asks 4.5:1 for normal text.
 * The panel is translucent: it is composited over the page background before measuring.
 * Run with -Dmelodix.audit.report=true to print the findings without failing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SettingsContrastTest {
    private static final double AA = 4.5;
    private static final String[] THEMES = {"dark", "light"};
    private static final String[] ACCENTS = {"#D4D4D8", "#60A5FA", "#4C63D2", "#A78BFA", "#F472B6", "#F87171", "#4ADE80", "#FB923C"};
    private static final int[] INTENSITIES = {0, 60, 100};
    private static final int[] OPACITIES = {30, 70, 100};
    private static final String[] SURFACES = {"glass", "matte", "outline"};

    @Test public void textIsReadableOnEverySurfaceTheUserCanChoose() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Preferences prefs = new Preferences(new AndroidPrefStore(activity));
        List<String> findings = new ArrayList<String>();
        double worst = 99;
        for (String theme : THEMES) for (String accent : ACCENTS) for (int intensity : INTENSITIES)
            for (int opacity : OPACITIES) for (String surface : SURFACES) {
                prefs.set(Appearance.THEME, theme);
                prefs.set(Appearance.ACCENT, accent);
                prefs.set(Appearance.GLASS_INTENSITY, String.valueOf(intensity));
                prefs.set(Appearance.PANEL_OPACITY, String.valueOf(opacity));
                prefs.set(Appearance.SURFACE, surface);
                GlassStyle s = new GlassStyle(activity);
                int behind = behindText(s, surface);
                double textRatio = contrast(s.text, behind);
                double subRatio = contrast(s.subtext, behind);
                worst = Math.min(worst, Math.min(textRatio, subRatio));
                String where = theme + " / " + accent + " / intensity " + intensity + " / opacity " + opacity + " / " + surface;
                if (textRatio < AA) findings.add(String.format("%s: text %.2f:1", where, textRatio));
                if (subRatio < AA) findings.add(String.format("%s: secondary text %.2f:1", where, subRatio));
            }
        String report = findings.isEmpty() ? "no finding" : findings.size() + " finding(s), worst ratio " + String.format("%.2f", worst) + ":1\n  " + join(findings, 25);
        System.out.println("CONTRAST " + report);
        if (System.getProperty("melodix.audit.report") == null) assertTrue("contrast " + report, findings.isEmpty());
    }

    /** A look that already reads well keeps its colours exactly: the fix only moves text that was too faint. */
    @Test public void defaultLooksKeepTheirSecondaryTextColour() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Preferences prefs = new Preferences(new AndroidPrefStore(activity));
        prefs.set(Appearance.THEME, "dark");
        assertTrue("dark default keeps its grey", new GlassStyle(activity).subtext == Color.rgb(179, 179, 179));
        prefs.set(Appearance.THEME, "light");
        assertTrue("light default keeps its grey", new GlassStyle(activity).subtext == Color.rgb(92, 92, 96));
    }

    /** The colour the text sits on: the page background for an outline, the matte panel, or the glass panel over the page. */
    private static int behindText(GlassStyle s, String surface) {
        if ("outline".equals(surface)) return s.background;
        if ("matte".equals(surface)) return s.dark ? 0xff1f1f23 : 0xfff2f2f4;
        return over(s.panel, s.background);
    }

    private static int over(int top, int bottom) {
        float a = Color.alpha(top) / 255f;
        return Color.rgb(Math.round(Color.red(top) * a + Color.red(bottom) * (1 - a)),
                Math.round(Color.green(top) * a + Color.green(bottom) * (1 - a)),
                Math.round(Color.blue(top) * a + Color.blue(bottom) * (1 - a)));
    }

    static double luminance(int c) {
        double r = lin(Color.red(c)), g = lin(Color.green(c)), b = lin(Color.blue(c));
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double lin(int v) {
        double s = v / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    static double contrast(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static String join(List<String> list, int max) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < list.size() && i < max; i++) {
            if (i > 0) b.append("\n  ");
            b.append(list.get(i));
        }
        if (list.size() > max) b.append("\n  ... and ").append(list.size() - max).append(" more");
        return b.toString();
    }
}
