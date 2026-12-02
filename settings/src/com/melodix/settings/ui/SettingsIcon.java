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
        switch (kind) {
            case APPEARANCE:
                c.drawCircle(12, 12, 9, paint);
                path.reset();
                rect.set(3, 3, 21, 21);
                path.arcTo(rect, -90, 180);
                path.close();
                paint.setStyle(Paint.Style.FILL);
                c.drawPath(path, paint);
                paint.setStyle(Paint.Style.STROKE);
                break;
            case INTERFACE:
                c.drawRoundRect(3, 3, 10, 10, 2, 2, paint);
                c.drawRoundRect(14, 3, 21, 10, 2, 2, paint);
                c.drawRoundRect(3, 14, 10, 21, 2, 2, paint);
                c.drawRoundRect(14, 14, 21, 21, 2, 2, paint);
                break;
            case PLAYBACK:
                c.drawCircle(12, 12, 9, paint);
                path.reset();
                path.moveTo(10, 8.5f);
                path.lineTo(16, 12);
                path.lineTo(10, 15.5f);
                path.close();
                paint.setStyle(Paint.Style.FILL);
                c.drawPath(path, paint);
                paint.setStyle(Paint.Style.STROKE);
                break;
            case LIBRARY:
                c.drawLine(4, 6, 20, 6, paint);
                c.drawLine(4, 11, 16, 11, paint);
                c.drawLine(4, 16, 12, 16, paint);
                c.drawCircle(18, 16, 2.5f, paint);
                c.drawLine(20.5f, 16, 20.5f, 9, paint);
                break;
            case NOTIFICATIONS:
                path.reset();
                path.moveTo(6, 16);
                path.lineTo(6, 11);
                rect.set(6, 5, 18, 17);
                path.arcTo(rect, 180, 180);
                path.lineTo(18, 16);
                path.lineTo(20, 18);
                path.lineTo(4, 18);
                path.close();
                c.drawPath(path, paint);
                c.drawLine(10, 21, 14, 21, paint);
                break;
            case STORAGE:
                c.drawOval(4, 4, 20, 9, paint);
                c.drawLine(4, 6.5f, 4, 17.5f, paint);
                c.drawLine(20, 6.5f, 20, 17.5f, paint);
                rect.set(4, 13, 20, 22);
                path.reset();
                path.arcTo(rect, 180, 180);
                c.drawPath(path, paint);
                break;
            case BACK:
                path.reset();
                path.moveTo(15, 5);
                path.lineTo(8, 12);
                path.lineTo(15, 19);
                c.drawPath(path, paint);
                break;
            case ACCOUNT:
                c.drawCircle(12, 8.5f, 4, paint);
                rect.set(4, 13, 20, 27);
                path.reset();
                path.arcTo(rect, 180, 180);
                c.drawPath(path, paint);
                break;
            case CHEVRON:
                path.reset();
                path.moveTo(9, 5);
                path.lineTo(16, 12);
                path.lineTo(9, 19);
                c.drawPath(path, paint);
                break;
            default:
                break;
        }
        c.restore();
    }
}
