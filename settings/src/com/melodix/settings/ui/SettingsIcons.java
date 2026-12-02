package com.melodix.settings.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import java.text.Normalizer;
import java.util.Locale;

/**
 * The line icons of the settings, drawn on a 24-unit grid so that every one shares the same stroke weight.
 *
 * One drawing routine serves the hub (SettingsIcon, a View) and the main Paramètres screen (a Drawable returned by
 * forLabel): the same setting shows the same icon everywhere. forLabel picks the icon from the title of a row, so the
 * rows that the shell builds need no change to get a fitting icon.
 */
public final class SettingsIcons {
    static final int APPEARANCE = 0, INTERFACE = 1, PLAYBACK = 2, LIBRARY = 3, NOTIFICATIONS = 4, STORAGE = 5, BACK = 6, CHEVRON = 7,
            ACCOUNT = 8, LOGOUT = 9, TIMER = 10, SHUFFLE = 11, REPEAT = 12, SYNC = 13, SEARCH = 14, HEART = 15, IMAGE = 16, LOCK = 17,
            PULSE = 18, SLIDERS = 19, CLOUD = 20, INFO = 21;
    static final int COUNT = 22;

    private SettingsIcons() { }

    /** An icon for the title of a settings row. Never null: a title that matches nothing gets the information icon. */
    /** The ">" arrow at the end of a row that opens something, as a view of fixed size (used by the main settings list). */
    public static android.view.View chevron(Context context, int color) {
        return new SettingsIcon(context, SettingsIcon.CHEVRON, color);
    }

    public static Drawable forLabel(Context context, String label, int color) {
        float density = context.getResources().getDisplayMetrics().density;
        return new IconDrawable(kindFor(label), color, Math.round(20 * density));
    }

    /** The kind of icon for a row title; accents and case do not matter. The first matching rule wins. */
    static int kindFor(String label) {
        String s = Normalizer.normalize(label == null ? "" : label, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        if (has(s, "deconnect", "deconnex")) return LOGOUT;
        if (has(s, "minuteur", "veille", "sommeil")) return TIMER;
        if (has(s, "aleatoire")) return SHUFFLE;
        if (has(s, "repetition")) return REPEAT;
        if (has(s, "synchronis", "actualis")) return SYNC;
        if (has(s, "recherch")) return SEARCH;
        if (has(s, "like", "favori")) return HEART;
        if (has(s, "pochette", "canvas", "visuel")) return IMAGE;
        if (has(s, "notification")) return NOTIFICATIONS;
        if (has(s, "autorisation")) return LOCK;
        if (has(s, "stockage", "cache")) return STORAGE;
        if (has(s, "historique", "evenement", "diagnostic", "libraryv3")) return PULSE;
        if (has(s, "apparence", "theme", "couleur", "accent")) return APPEARANCE;
        if (has(s, "interface", "navigation", "animation", "flou")) return INTERFACE;
        if (has(s, "melodix")) return SLIDERS;
        if (has(s, "bibliotheque", "playlist")) return LIBRARY;
        if (has(s, "compte", "profil")) return ACCOUNT;
        if (has(s, "lecture", "audio", "qualite", "volume", "lecteur")) return PLAYBACK;
        if (has(s, "connexion", "session", "spotify")) return CLOUD;
        return INFO;
    }

    private static boolean has(String s, String... words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    /** Draws one icon on the 24-unit grid. The canvas is already scaled; the paint is a round-capped stroke. */
    static void draw(Canvas c, int kind, Paint paint, Path path, RectF rect) {
        switch (kind) {
            case APPEARANCE:
                c.drawCircle(12, 12, 9, paint);
                path.reset();
                rect.set(3, 3, 21, 21);
                path.arcTo(rect, -90, 180);
                path.close();
                fill(c, path, paint);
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
                fill(c, path, paint);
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
                // A database: a top ellipse, two sides, and two lower arcs that bow downward (start 0, sweep 180).
                c.drawOval(4, 3, 20, 9, paint);
                c.drawLine(4, 6, 4, 18, paint);
                c.drawLine(20, 6, 20, 18, paint);
                path.reset();
                rect.set(4, 9, 20, 15);
                path.arcTo(rect, 0, 180);
                rect.set(4, 15, 20, 21);
                path.moveTo(20, 18);
                path.arcTo(rect, 0, 180);
                c.drawPath(path, paint);
                break;
            case BACK:
                path.reset();
                path.moveTo(15, 5);
                path.lineTo(8, 12);
                path.lineTo(15, 19);
                c.drawPath(path, paint);
                break;
            case CHEVRON:
                path.reset();
                path.moveTo(9, 5);
                path.lineTo(16, 12);
                path.lineTo(9, 19);
                c.drawPath(path, paint);
                break;
            case ACCOUNT:
                c.drawCircle(12, 8.5f, 4, paint);
                rect.set(4, 13, 20, 27);
                path.reset();
                path.arcTo(rect, 180, 180);
                c.drawPath(path, paint);
                break;
            case LOGOUT:
                path.reset();
                path.moveTo(10, 4);
                path.lineTo(5, 4);
                path.lineTo(5, 20);
                path.lineTo(10, 20);
                path.moveTo(11, 12);
                path.lineTo(20, 12);
                path.moveTo(16, 8);
                path.lineTo(20, 12);
                path.lineTo(16, 16);
                c.drawPath(path, paint);
                break;
            case TIMER:
                c.drawCircle(12, 13, 8, paint);
                path.reset();
                path.moveTo(12, 9);
                path.lineTo(12, 13);
                path.lineTo(15, 15);
                path.moveTo(9, 3);
                path.lineTo(15, 3);
                c.drawPath(path, paint);
                break;
            case SHUFFLE:
                path.reset();
                path.moveTo(3, 7);
                path.lineTo(7, 7);
                path.cubicTo(12, 7, 12, 17, 17, 17);
                path.lineTo(20, 17);
                path.moveTo(3, 17);
                path.lineTo(7, 17);
                path.cubicTo(12, 17, 12, 7, 17, 7);
                path.lineTo(20, 7);
                path.moveTo(18, 14.5f);
                path.lineTo(20.5f, 17);
                path.lineTo(18, 19.5f);
                path.moveTo(18, 4.5f);
                path.lineTo(20.5f, 7);
                path.lineTo(18, 9.5f);
                c.drawPath(path, paint);
                break;
            case REPEAT:
                path.reset();
                path.moveTo(5, 11);
                path.lineTo(5, 9);
                path.quadTo(5, 7, 7, 7);
                path.lineTo(19, 7);
                path.moveTo(16, 4);
                path.lineTo(19, 7);
                path.lineTo(16, 10);
                path.moveTo(19, 13);
                path.lineTo(19, 15);
                path.quadTo(19, 17, 17, 17);
                path.lineTo(5, 17);
                path.moveTo(8, 14);
                path.lineTo(5, 17);
                path.lineTo(8, 20);
                c.drawPath(path, paint);
                break;
            case SYNC:
                path.reset();
                rect.set(4, 4, 20, 20);
                path.arcTo(rect, 200, 140);
                path.moveTo(20, 5);
                path.lineTo(20, 10);
                path.lineTo(15, 10);
                path.moveTo(4, 19);
                path.lineTo(4, 14);
                path.lineTo(9, 14);
                c.drawPath(path, paint);
                path.reset();
                path.arcTo(rect, 20, 140);
                c.drawPath(path, paint);
                break;
            case SEARCH:
                c.drawCircle(10.5f, 10.5f, 6.5f, paint);
                c.drawLine(15.5f, 15.5f, 20, 20, paint);
                break;
            case HEART:
                path.reset();
                path.moveTo(12, 20.5f);
                path.cubicTo(5, 15, 3, 11.5f, 3, 8.5f);
                path.cubicTo(3, 5.5f, 5.5f, 4, 7.5f, 4);
                path.cubicTo(9.5f, 4, 11, 5, 12, 6.8f);
                path.cubicTo(13, 5, 14.5f, 4, 16.5f, 4);
                path.cubicTo(18.5f, 4, 21, 5.5f, 21, 8.5f);
                path.cubicTo(21, 11.5f, 19, 15, 12, 20.5f);
                path.close();
                c.drawPath(path, paint);
                break;
            case IMAGE:
                c.drawRoundRect(3, 5, 21, 19, 2, 2, paint);
                c.drawCircle(8.5f, 10, 1.8f, paint);
                path.reset();
                path.moveTo(3, 17);
                path.lineTo(9, 12);
                path.lineTo(13, 16);
                path.lineTo(15.5f, 13.5f);
                path.lineTo(21, 18);
                c.drawPath(path, paint);
                break;
            case LOCK:
                c.drawRoundRect(5, 11, 19, 21, 2, 2, paint);
                path.reset();
                path.moveTo(8, 11);
                path.lineTo(8, 8);
                rect.set(8, 3, 16, 13);
                path.arcTo(rect, 180, 180);
                path.lineTo(16, 11);
                c.drawPath(path, paint);
                break;
            case PULSE:
                path.reset();
                path.moveTo(3, 12);
                path.lineTo(7, 12);
                path.lineTo(9.5f, 6);
                path.lineTo(13.5f, 18);
                path.lineTo(16, 12);
                path.lineTo(21, 12);
                c.drawPath(path, paint);
                break;
            case SLIDERS:
                c.drawLine(4, 7, 20, 7, paint);
                c.drawLine(4, 12, 20, 12, paint);
                c.drawLine(4, 17, 20, 17, paint);
                fillCircle(c, 9, 7, 2.2f, paint);
                fillCircle(c, 15, 12, 2.2f, paint);
                fillCircle(c, 8, 17, 2.2f, paint);
                break;
            case CLOUD:
                path.reset();
                path.moveTo(7, 18);
                path.cubicTo(3.5f, 18, 3, 13, 6.5f, 12.3f);
                path.cubicTo(6.5f, 8, 12, 6, 15, 9.5f);
                path.cubicTo(19, 8.5f, 21.5f, 12, 19.5f, 14.5f);
                path.cubicTo(21.5f, 16, 20.5f, 18, 18, 18);
                path.close();
                c.drawPath(path, paint);
                break;
            default:
                c.drawCircle(12, 12, 9, paint);
                c.drawLine(12, 11, 12, 16, paint);
                c.drawLine(12, 8, 12, 8.1f, paint);
                break;
        }
    }

    private static void fill(Canvas c, Path path, Paint paint) {
        Paint.Style before = paint.getStyle();
        paint.setStyle(Paint.Style.FILL);
        c.drawPath(path, paint);
        paint.setStyle(before);
    }

    private static void fillCircle(Canvas c, float x, float y, float r, Paint paint) {
        Paint.Style before = paint.getStyle();
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(x, y, r, paint);
        paint.setStyle(before);
    }

    /** The icon as a Drawable. It reports its size, because an ImageView draws nothing for a drawable with no intrinsic size. */
    static final class IconDrawable extends Drawable {
        private final int kind;
        private final int size;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        IconDrawable(int kind, int color, int sizePx) {
            this.kind = kind;
            this.size = sizePx;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.9f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            float scale = Math.min(b.width(), b.height()) / 24f;
            if (scale <= 0) return;
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(scale, scale);
            SettingsIcons.draw(canvas, kind, paint, path, rect);
            canvas.restore();
        }

        @Override public int getIntrinsicWidth() { return size; }

        @Override public int getIntrinsicHeight() { return size; }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }

        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
