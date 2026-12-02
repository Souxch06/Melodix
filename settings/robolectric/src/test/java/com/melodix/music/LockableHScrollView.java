package com.melodix.music;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.HorizontalScrollView;

/** TEST STAND-IN: the real class exists only as smali; it is a HorizontalScrollView whose scrolling can be locked. */
public final class LockableHScrollView extends HorizontalScrollView {
    public boolean j;
    public LockableHScrollView(Context c, AttributeSet a) { super(c, a); }
    public void setScrollingEnabled(boolean enabled) { j = enabled; }
}
