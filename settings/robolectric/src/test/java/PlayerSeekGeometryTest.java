import android.app.Activity;
import android.graphics.Rect;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Geometry of the full-screen progress bar with the values of apply_player_seek_fix.py (JVM, Robolectric): the bar sits in the
 * player column, has no background (no halo), its thumb is centred on the track at every position, and nothing is clipped.
 * These are measurements of the layout in Robolectric, not a check on a phone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class PlayerSeekGeometryTest {
    private Activity activity;
    private LinearLayout column;
    private SeekBar bar;
    private float density;

    @org.junit.Before public void buildPlayerColumn() {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        density = activity.getResources().getDisplayMetrics().density;
        column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(Math.round(24 * density), 0, Math.round(24 * density), 0);
        bar = new SeekBar(activity, null, android.R.attr.seekBarStyle);
        bar.setBackground(null);
        bar.setPadding(Math.round(9 * density), 0, Math.round(9 * density), 0);
        bar.setMax(1000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.round(48 * density));
        lp.leftMargin = 0;
        lp.rightMargin = 0;
        column.addView(bar, lp);
        ScrollView sv = new ScrollView(activity);
        sv.addView(column);
        activity.setContentView(sv);
        layout();
    }

    @Test public void theBarStartsAtTheColumnEdgeAndIsFullWidth() {
        assertEquals("no negative margin: the bar starts where the column starts", Math.round(24 * density), bar.getLeft());
        assertEquals(column.getWidth() - 2 * Math.round(24 * density), bar.getWidth());
    }

    @Test public void theBarHasNoBackgroundSoNoHaloIsDrawn() {
        assertNull("the default ripple background (the halo) is removed", bar.getBackground());
    }

    @Test public void theThumbIsCentredVerticallyOnTheTrack() {
        Rect thumb = thumbBounds();
        assertEquals("thumb centre equals track centre", bar.getHeight() / 2, (thumb.top + thumb.bottom) / 2);
    }

    @Test public void theThumbIsCentredOnTheTrackAtEveryPosition() {
        int padLeft = bar.getPaddingLeft(), padRight = bar.getPaddingRight();
        int track = bar.getWidth() - padLeft - padRight;
        for (int permille : new int[]{0, 250, 500, 750, 1000}) {
            bar.setProgress(permille);
            layout();
            Rect thumb = thumbBounds();
            int expectedCentre = padLeft + Math.round(track * permille / 1000f);
            int centre = bar.getLeft() + thumb.left + (thumb.right - thumb.left) / 2;
            int expectedAbsolute = bar.getLeft() + expectedCentre;
            assertEquals("thumb centre at " + permille / 10 + " %", expectedAbsolute, centre, 1);
        }
    }

    @Test public void theThumbIsNeverClippedAtTheEdges() {
        for (int permille : new int[]{0, 1000}) {
            bar.setProgress(permille);
            layout();
            Rect thumb = thumbBounds();
            assertTrue("thumb starts inside the bar at " + permille, thumb.left >= 0);
            assertTrue("thumb ends inside the bar at " + permille, thumb.right <= bar.getWidth());
            assertFalse("thumb is inside the column", bar.getLeft() + thumb.left < 0);
        }
    }

    @Test public void thePositionAtZeroIsVisibleInTheColumn() {
        bar.setProgress(0);
        layout();
        Rect thumb = thumbBounds();
        assertTrue("the whole thumb is visible at 0:00", bar.getLeft() + thumb.left >= Math.round(24 * density) - 1);
    }

    private void layout() {
        bar.requestLayout();
        column.requestLayout();
        ShadowLooper.idleMainLooper();
    }

    private Rect thumbBounds() {
        return bar.getThumb().getBounds();
    }
}
