package edu.ustc.classroom.android;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

final class ObservatoryDrawable extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius;
    private int alpha = 255;
    ObservatoryDrawable(float radius) { this.radius = radius; }
    @Override public void draw(Canvas canvas) {
        var bounds = getBounds();
        int layer = canvas.saveLayerAlpha(new android.graphics.RectF(bounds), alpha);
        // Leaf colors have their own alpha; every redraw starts with an opaque base.
        paint.setColor(android.graphics.Color.WHITE);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, 0, bounds.width(), bounds.height(),
                0xff233e30, 0xff4d6a4a, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, radius, radius, paint);
        paint.setShader(null);
        canvas.save();
        var clip = new android.graphics.Path();
        clip.addRoundRect(new android.graphics.RectF(bounds), radius, radius, android.graphics.Path.Direction.CW);
        canvas.clipPath(clip);
        paint.setColor(0x12deedb6);
        canvas.drawCircle(bounds.right, bounds.top, bounds.height() * .8f, paint);
        paint.setColor(0x28e2edcc);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        float cx = bounds.right - bounds.width() * .12f;
        float cy = bounds.centerY();
        for (int i = 0; i < 3; i++) {
            float y = cy + bounds.height() * (.18f * i - .25f);
            var leaf = new android.graphics.Path();
            leaf.moveTo(cx, y + 20);
            leaf.quadTo(cx - 44, y - 30, cx - 58, y - 10);
            leaf.quadTo(cx - 52, y + 18, cx, y + 20);
            canvas.drawPath(leaf, paint);
        }
        canvas.drawLine(cx, cy - bounds.height() * .45f, cx, bounds.bottom, paint);
        canvas.restore();
        canvas.restoreToCount(layer);
    }
    @Override public void setAlpha(int alpha) { this.alpha = alpha; invalidateSelf(); }
    @Override public int getAlpha() { return alpha; }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
