import android.app.Activity;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.melodix.settings.ui.AppearanceActivity;
import com.melodix.settings.ui.BehaviourActivity;
import com.melodix.settings.ui.LibrarySettingsActivity;
import com.melodix.settings.ui.NotificationsSettingsActivity;
import com.melodix.settings.ui.PlaybackSettingsActivity;
import com.melodix.settings.ui.SettingsHubActivity;
import com.melodix.settings.ui.SystemInfoActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertTrue;

/**
 * Display audit of every settings page, measured by the framework's own layout (Robolectric): no screenshot, so it
 * checks what can be measured. Each page is built on a phone, on a small phone, and with large system text.
 *
 *  - touch targets: a visible clickable view is at least 48 dp high (Material and Android accessibility guidance);
 *  - overflow: nothing extends past the right edge of the screen;
 *  - text: no text is cut off (ellipsized, or wider than the room it has).
 *
 * Run with -Dmelodix.audit.report=true to print the findings without failing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class SettingsDisplayAuditTest {
    private static final float MIN_TOUCH_DP = 48f;

    @SuppressWarnings("unchecked")
    private static final Class<? extends Activity>[] PAGES = new Class[]{
            SettingsHubActivity.class, AppearanceActivity.class, BehaviourActivity.class, PlaybackSettingsActivity.class,
            LibrarySettingsActivity.class, NotificationsSettingsActivity.class, SystemInfoActivity.class};

    @Test public void phone() { audit("phone", "w411dp-h891dp-xxhdpi", 1.0f); }

    @Test public void smallPhone() { audit("small phone", "w320dp-h568dp-xhdpi", 1.0f); }

    @Test public void largeText() { audit("large text 1.3", "w411dp-h891dp-xxhdpi", 1.3f); }

    @Test public void largestText() { audit("largest text 1.5", "w360dp-h740dp-xxhdpi", 1.5f); }

    private void audit(String setting, String qualifiers, float fontScale) {
        List<String> findings = new ArrayList<String>();
        for (Class<? extends Activity> page : PAGES) {
            RuntimeEnvironment.setQualifiers("+" + qualifiers);
            RuntimeEnvironment.setFontScale(fontScale);
            Activity activity = Robolectric.buildActivity(page).setup().get();
            View decor = activity.getWindow().getDecorView();
            float density = activity.getResources().getDisplayMetrics().density;
            int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
            walk(decor, page.getSimpleName(), density, screenWidth, findings);
        }
        String report = findings.isEmpty() ? "no finding" : findings.size() + " finding(s):\n  " + join(findings);
        System.out.println("AUDIT [" + setting + "] " + report);
        if (System.getProperty("melodix.audit.report") == null) assertTrue("display audit [" + setting + "] " + report, findings.isEmpty());
    }

    private static void walk(View v, String page, float density, int screenWidth, List<String> out) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v.isClickable() && v.getWidth() > 0 && v.getHeight() > 0 && v.getHeight() < MIN_TOUCH_DP * density - 1
                && !isInsideClickable(v)) {
            out.add(page + ": touch target " + Math.round(v.getHeight() / density) + "dp high (min 48): " + describe(v));
        }
        if (v.getWidth() > 0) {
            int[] loc = new int[2];
            v.getLocationInWindow(loc);
            if (loc[0] + v.getWidth() > screenWidth + 1) {
                out.add(page + ": goes " + Math.round((loc[0] + v.getWidth() - screenWidth) / density) + "dp past the right edge: " + describe(v));
            }
        }
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            Layout layout = t.getLayout();
            if (layout != null && t.getWidth() > 0 && t.getText().length() > 0) {
                int last = layout.getLineCount() - 1;
                if (layout.getEllipsisCount(last) > 0) {
                    out.add(page + ": text is cut with an ellipsis: " + describe(v));
                } else if (t.getMaxLines() == 1 && layout.getLineWidth(0) > t.getWidth() - t.getTotalPaddingLeft() - t.getTotalPaddingRight() + 1) {
                    out.add(page + ": single-line text wider than its room: " + describe(v));
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), page, density, screenWidth, out);
        }
    }

    /** A control inside a larger clickable row is operated through that row: only the outermost one is measured. */
    private static boolean isInsideClickable(View v) {
        for (android.view.ViewParent p = v.getParent(); p instanceof View; p = p.getParent()) {
            if (((View) p).isClickable()) return true;
        }
        return false;
    }

    private static String describe(View v) {
        String text = v instanceof TextView ? " '" + ((TextView) v).getText() + "'" : "";
        CharSequence d = v.getContentDescription();
        return v.getClass().getSimpleName() + text + (d != null ? " [" + d + "]" : "") + " " + v.getWidth() + "x" + v.getHeight() + "px";
    }

    private static String join(List<String> list) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) b.append("\n  ");
            b.append(list.get(i));
        }
        return b.toString();
    }
}
