package com.melodix.settings.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Line icons for the settings screens, drawn on a 24-unit grid so every category shares one stroke weight. */
final class SettingsIcon extends View {
    static final int APPEARANCE = 0, INTERFACE = 1, PLAYBACK = 2, LIBRARY = 3, NOTIFICATIONS = 4, STORAGE = 5, BACK = 6, CHEVRON = 7, ACCOUNT = 8;

    private final int kind;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    SettingsIcon(Context c, int kind, int color) {
        super(c);
        this.kind = kind;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    /**
     * A custom View without onMeasure takes the whole space its parent offers when laid out with WRAP_CONTENT: a chevron
     * then filled the row, squeezed the title to zero width and stretched the row over the whole page. The icon keeps its
     * fixed 24 dp size regardless of its layout parameters.
     */
    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int size = Math.round(24 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(size, size);
    }

    @Override protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight()) / 24f;
        c.save();
        c.scale(s, s);
        SettingsIcons.draw(c, kind, paint, path, rect);
        c.restore();
    }
}
