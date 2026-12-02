package androidx.constraintlayout.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/**
 * TEST STAND-IN for the AndroidX class of the same name (only its compiled form is in the APK): a plain FrameLayout, so the
 * layout can be inflated on the JVM. Constraints are not solved; AppLayoutTest gives the content area its size itself.
 */
public class ConstraintLayout extends FrameLayout {
    public ConstraintLayout(Context c) { super(c); }
    public ConstraintLayout(Context c, AttributeSet a) { super(c, a); }
    public ConstraintLayout(Context c, AttributeSet a, int s) { super(c, a, s); }
}
