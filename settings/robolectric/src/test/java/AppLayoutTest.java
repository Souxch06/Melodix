import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.SeekBar;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The launch screen of a BUILT APK, on the JVM: Robolectric loads the APK's own compiled resources (resources.arsc and the
 * compiled layouts, themes and styles), inflates the real activity_main of each of the four variants (portrait, landscape,
 * w600dp, w600dp landscape) with the real Java view classes of the app, opens the player panel, measures, lays out and draws
 * it, and lets the app's own restyle code run (PreviewUiRestyle, PreviewPlayerChrome, PreviewPlayerTiles), on API 28, 31, 33
 * and 34. An exception anywhere in that chain would be an exception on the phone.
 *
 * It also checks the contract between the compiled code and the layout: every view that the smali looks up by id and casts
 * (scripts/extract_view_casts.py) must exist in every variant and be of the type the code casts it to, otherwise the app
 * ends in a ClassCastException or a NullPointerException on the first screen.
 *
 * What it does NOT prove: it is not a launch on Android (no ART, no WebView, no Chromium, no real window system). Three
 * classes are stand-ins because only their compiled form exists here: androidx ConstraintLayout and CardView (plain
 * FrameLayouts, constraints are not solved: the content area is given its size by the test) and LockableHScrollView
 * (a HorizontalScrollView). Casts to those three types are counted as "standIn", not as verified.
 *
 * Run, from settings/robolectric (APK decoded with apktool beforehand, Android and monitor jars as for the other tests):
 *   python3 ../../scripts/extract_view_casts.py DECODED_DIR casts.tsv
 *   mvn test -Dmelodix.root=../.. -Dmelodix.androidjar=... -Dmelodix.monitorjar=... \
 *            -Dmelodix.apk=/abs/path/app.apk -Dmelodix.casts=/abs/path/casts.tsv
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 31, 33, 34}, application = android.app.Application.class)
public class AppLayoutTest {
    /**
     * name, qualifiers, width, height, the layout file Android must select. w600dp means "available width of at least
     * 600dp": a phone in landscape (891dp) takes layout-w600dp-land, and layout-land is only for narrow landscape screens.
     * The test checks the selected file itself, so a qualifier set that misses a folder fails instead of passing silently.
     */
    private static final String[][] VARIANTS = {
            {"portrait", "w411dp-h891dp-xxhdpi", "1233", "2673", "res/layout/activity_main.xml"},
            {"narrow-landscape", "w568dp-h320dp-land-xhdpi", "1136", "640", "res/layout-land/activity_main.xml"},
            {"w600dp", "w800dp-h1280dp-xhdpi", "1600", "2560", "res/layout-w600dp/activity_main.xml"},
            {"landscape-phone", "w891dp-h411dp-land-xxhdpi", "2673", "1233", "res/layout-w600dp-land/activity_main.xml"},
            {"w600dp-land", "w1280dp-h800dp-land-xhdpi", "2560", "1600", "res/layout-w600dp-land/activity_main.xml"},
    };
    private static final String[] FOLDERS = {"res/layout/activity_main.xml", "res/layout-land/activity_main.xml",
            "res/layout-w600dp/activity_main.xml", "res/layout-w600dp-land/activity_main.xml"};
    private static final Set<String> STAND_INS = new HashSet<String>(java.util.Arrays.asList(
            "androidx.constraintlayout.widget.ConstraintLayout", "androidx.cardview.widget.CardView",
            "com.melodix.music.LockableHScrollView"));

    private static int id(Context c, String name) { return c.getResources().getIdentifier(name, "id", c.getPackageName()); }

    /** The layout file that Android selects for the current configuration of the activity. */
    private static String selected(Activity activity) {
        android.util.TypedValue value = new android.util.TypedValue();
        int layout = activity.getResources().getIdentifier("activity_main", "layout", activity.getPackageName());
        activity.getResources().getValue(layout, value, true);
        return String.valueOf(value.string);
    }

    /** Inflates the real layout of a variant in a themed activity, as MainActivity's setContentView does. */
    private static View inflate(Activity activity) {
        String pkg = activity.getPackageName();
        int theme = activity.getResources().getIdentifier("Theme.Spotifuck", "style", pkg);
        assertTrue("the app theme is in the APK's resources", theme != 0);
        activity.setTheme(theme);
        int layout = activity.getResources().getIdentifier("activity_main", "layout", pkg);
        assertTrue("activity_main is in the APK's resources", layout != 0);
        return LayoutInflater.from(activity).inflate(layout, null);
    }

    @Test public void everyVariantInflatesLaysOutAndDrawsWithTheRealViewClasses() {
        assertNotNull("run with -Dmelodix.apk (see the class comment)", System.getProperty("melodix.apk"));
        Set<String> exercised = new TreeSet<String>();
        for (String[] v : VARIANTS) {
            int w = Integer.parseInt(v[2]), h = Integer.parseInt(v[3]);
            RuntimeEnvironment.setQualifiers(v[1]);
            ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).create();
            Activity activity = controller.get();
            assertEquals(v[0] + ": the layout file Android selects", v[4], selected(activity));
            exercised.add(v[4]);
            View root = inflate(activity);
            activity.setContentView(root, new ViewGroup.LayoutParams(w, h));
            controller.start().postCreate(null).resume().visible();
            // The player screen: its panel open, the other panels closed, the content area given the size that the
            // ConstraintLayout of the real screen gives it (the stand-in does not solve constraints).
            ViewGroup nativeRoot = root.findViewById(id(activity, "nativeRoot"));
            assertNotNull(v[0] + ": nativeRoot", nativeRoot);
            nativeRoot.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;
            nativeRoot.getLayoutParams().height = ViewGroup.LayoutParams.MATCH_PARENT;
            for (String n : new String[] {"nativeSearchPanel", "nativeGenreScroll", "nativeLibraryCategories", "nativeRowsScroll"}) {
                View other = root.findViewById(id(activity, n));
                if (other != null) other.setVisibility(View.GONE);
            }
            View panel = root.findViewById(id(activity, "nativePlayerPanel"));
            assertNotNull(v[0] + ": nativePlayerPanel", panel);
            panel.setVisibility(View.VISIBLE);
            View found = root.findViewById(id(activity, "nativePlayerProgress"));
            assertTrue(v[0] + ": nativePlayerProgress is a SeekBar", found instanceof SeekBar);
            for (int pass = 0; pass < 3; pass++) {
                root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                root.layout(0, 0, w, h);
                ShadowLooper.idleMainLooper();   // the app's own restyle passes run here: an exception would surface in this call
            }
            root.draw(new Canvas(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)));
            assertTrue(v[0] + ": the progress bar is on screen", found.getWidth() > 0 && found.getHeight() > 0);
            assertTrue(v[0] + ": the player panel is on screen", panel.getWidth() > 0 && panel.getHeight() > 0);
        }
        assertEquals("all four activity_main files of the APK were exercised", new TreeSet<String>(java.util.Arrays.asList(FOLDERS)), exercised);
    }

    @SuppressWarnings("unchecked")
    @Test public void theViewsTheCodeLooksUpAreInEveryVariantAndOfTheTypeItCastsThemTo() throws Exception {
        String file = System.getProperty("melodix.casts");
        assertTrue("run with -Dmelodix.casts (see the class comment)", file != null && !"none".equals(file));
        java.util.List<String> rows = Files.readAllLines(Paths.get(file));
        assertTrue("the extractor found casts to check", rows.size() > 20);
        Set<String> presentSomewhere = new TreeSet<String>();
        Set<String>[] presentIn = new Set[VARIANTS.length];
        StringBuilder bad = new StringBuilder();
        int verified = 0, standIn = 0;
        for (int i = 0; i < VARIANTS.length; i++) {
            RuntimeEnvironment.setQualifiers(VARIANTS[i][1]);
            Activity activity = Robolectric.buildActivity(Activity.class).create().get();
            assertEquals(VARIANTS[i][0] + ": the layout file Android selects", VARIANTS[i][4], selected(activity));
            View root = inflate(activity);
            presentIn[i] = new TreeSet<String>();
            for (String line : rows) {
                String[] f = line.split("\t");
                View view = root.findViewById(id(activity, f[0]));
                if (view == null) continue;
                presentIn[i].add(f[0]);
                presentSomewhere.add(f[0]);
                if (STAND_INS.contains(f[1])) { if (i == 0) standIn++; continue; }
                Class<?> type;
                try { type = Class.forName(f[1]); } catch (ClassNotFoundException e) { bad.append(VARIANTS[i][0]).append(": ").append(f[0]).append(" is cast to ").append(f[1]).append(", a class that cannot be loaded\n"); continue; }
                if (type.isInstance(view)) { if (i == 0) verified++; }
                else bad.append(VARIANTS[i][0]).append(": ").append(f[0]).append(" is a ").append(view.getClass().getName())
                        .append(" but ").append(f[2]).append(" casts it to ").append(f[1]).append('\n');
            }
        }
        for (int i = 0; i < VARIANTS.length; i++) {
            Set<String> missing = new TreeSet<String>(presentSomewhere);
            missing.removeAll(presentIn[i]);
            if (!missing.isEmpty()) bad.append(VARIANTS[i][0]).append(" lacks views that the code looks up: ").append(missing).append('\n');
        }
        System.out.println("CASTS verified=" + verified + " standIn=" + standIn + " inLayout=" + presentSomewhere.size() + " of " + rows.size() + " lookups");
        assertEquals(bad.toString(), 0, bad.length());
        assertTrue("the layout holds the views of the player and of the shell", verified >= 20 && presentSomewhere.contains("nativePlayerProgress"));
    }
}
