package edu.ustc.classroom.android;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class NavigationIcon extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String kind;
    NavigationIcon(String kind, int color) {
        this.kind = kind;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.7f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }
    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        switch (kind) {
            case "箭头" -> {
                canvas.drawLine(9, 5, 16, 12, paint);
                canvas.drawLine(16, 12, 9, 19, paint);
            }
            case "密码" -> {
                canvas.drawRoundRect(5, 10, 19, 21, 2, 2, paint);
                canvas.drawArc(8, 2, 16, 15, 180, 180, false, paint);
                canvas.drawLine(12, 14, 12, 17, paint);
            }
            case "版本", "设置" -> {
                canvas.drawCircle(12, 12, 9, paint);
                canvas.drawPoint(12, 7, paint);
                canvas.drawLine(12, 11, 12, 17, paint);
            }
            case "我的" -> {
                canvas.drawCircle(12, 7, 3.3f, paint);
                canvas.drawArc(5, 12, 19, 24, 180, 180, false, paint);
            }
            case "采集", "AI" -> {
                canvas.drawRoundRect(3, 6, 21, 20, 3, 3, paint);
                canvas.drawCircle(12, 13, 4, paint);
                canvas.drawLine(8, 3, 16, 3, paint);
            }
            case "趋势", "报告" -> {
                canvas.drawLine(3, 3, 3, 21, paint);
                canvas.drawLine(3, 21, 21, 21, paint);
                var path = new Path();
                path.moveTo(6, 16); path.lineTo(11, 10); path.lineTo(15, 13); path.lineTo(21, 5);
                canvas.drawPath(path, paint);
            }
            case "历史", "记录" -> {
                canvas.drawCircle(12, 12, 9, paint);
                canvas.drawLine(12, 6, 12, 12, paint);
                canvas.drawLine(12, 12, 17, 14, paint);
            }
            case "互动", "消息", "提问", "回应" -> {
                canvas.drawRoundRect(3, 4, 21, 18, 4, 4, paint);
                canvas.drawLine(6, 18, 6, 22, paint);
                canvas.drawLine(6, 22, 11, 18, paint);
                canvas.drawLine(7, 9, 17, 9, paint);
                canvas.drawLine(7, 13, 14, 13, paint);
            }
            case "标记" -> {
                canvas.drawCircle(12, 9, 5, paint);
                canvas.drawLine(12, 14, 12, 21, paint);
                canvas.drawLine(8, 21, 16, 21, paint);
            }
            default -> {
                canvas.drawRoundRect(3, 4, 21, 20, 2, 2, paint);
                canvas.drawLine(12, 4, 12, 20, paint);
                canvas.drawLine(6, 8, 9, 8, paint);
                canvas.drawLine(15, 8, 18, 8, paint);
            }
        }
        canvas.restore();
    }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
