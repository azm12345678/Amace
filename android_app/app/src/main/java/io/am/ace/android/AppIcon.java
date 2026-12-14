package io.am.ace.android;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * Draws the Amace launcher mark (the mint "A" with orbit ring and satellite)
 * directly on a canvas. The in-app floating button runs inside the target
 * app's process, where cross-package PackageManager lookups may be filtered,
 * so the mark is painted from code instead of loading our launcher icon.
 */
final class AppIcon {

    private static final int VIEW = 108;
    private static final int ACCENT = 0xFF07C160;
    private static final int RING = 0x3307C160;
    private static final int INNER = 0xFFFFFFFF;
    private static final int SATELLITE = 0xFF7ADFA6;

    private AppIcon() {
    }

    /** Foreground mark only (transparent background), fitted to {@code px}. */
    static Bitmap foreground(int px) {
        int size = Math.max(1, px);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        // Fit the A (y 24..84) with a small margin, keeping the orbit ring.
        float scale = size / 72f;
        canvas.save();
        canvas.translate(size / 2f - 54 * scale, size / 2f - 54 * scale);
        canvas.scale(scale, scale);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.4f);
        paint.setColor(RING);
        canvas.drawCircle(54, 54, 32, paint);

        Path a = new Path();
        a.moveTo(54, 24);
        a.lineTo(82, 84);
        a.lineTo(66, 84);
        a.lineTo(54, 56);
        a.lineTo(42, 84);
        a.lineTo(26, 84);
        a.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ACCENT);
        canvas.drawPath(a, paint);

        Path inner = new Path();
        inner.moveTo(47, 64);
        inner.lineTo(61, 64);
        inner.lineTo(54, 47);
        inner.close();
        paint.setColor(INNER);
        canvas.drawPath(inner, paint);

        paint.setColor(SATELLITE);
        canvas.drawCircle(79, 25, 5, paint);
        canvas.restore();
        return bitmap;
    }
}
