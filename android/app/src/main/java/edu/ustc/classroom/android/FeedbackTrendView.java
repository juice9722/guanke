package edu.ustc.classroom.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public final class FeedbackTrendView extends View {
    static final int[] COLORS = {0xff266647, 0xff405daf, 0xff775b21, 0xff9d473b};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path();
    private final FeedbackSeries series;
    private final float density;
    private final String startLabel;
    private final String endLabel;
    private final int categories;
    public FeedbackTrendView(Context context) {
        this(context, FeedbackSeries.from(java.util.List.of(), System.currentTimeMillis()));
    }
    FeedbackTrendView(Context context, FeedbackSeries series) {
        this(context, series, 4);
    }
    FeedbackTrendView(Context context, FeedbackSeries series, int categories) {
        super(context);
        this.series = series;
        this.categories = categories;
        density = getResources().getDisplayMetrics().density;
        var time = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());
        startLabel = time.format(Instant.ofEpochMilli(series.startMinute * 60000));
        endLabel = time.format(Instant.ofEpochMilli((series.startMinute + 59) * 60000));
        setContentDescription("每分钟反馈次数折线图；下方文字分别列出投入、困惑、无聊和求助总次数。");
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = 28 * density;
        float top = 22 * density;
        float width = getWidth() - left - 8 * density;
        float height = getHeight() - top - 32 * density;
        int maximum = Math.max(1, series.maximum());
        paint.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
        paint.setStrokeWidth(density);
        paint.setColor(0xff5c6d83);
        canvas.drawText("次 / 分钟", 0, 14 * density, paint);
        for (int i = 0; i <= 2; i++) {
            float y = top + height * i / 2;
            paint.setColor(0xffe3e8ee);
            canvas.drawLine(left, y, left + width, y, paint);
        }
        paint.setColor(UiKit.MUTED);
        canvas.drawText(Integer.toString(maximum), 0, top + 5 * density, paint);
        canvas.drawText("0", 0, top + height, paint);
        canvas.drawText(startLabel, left,
                getHeight() - 6 * density, paint);
        canvas.drawText(endLabel, getWidth() - paint.measureText(endLabel), getHeight() - 6 * density, paint);
        for (int category = 0; category < categories; category++) {
            paint.setColor(COLORS[category]);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * density);
            line.reset();
            for (int minute = 0; minute < 60; minute++) {
                float x = left + width * minute / 59;
                float y = top + height * (1f - (float) series.count(category, minute) / maximum);
                if (minute == 0) { line.moveTo(x, y); } else { line.lineTo(x, y); }
            }
            canvas.drawPath(line, paint);
            paint.setStyle(Paint.Style.FILL);
            for (int minute = 0; minute < 60; minute++) {
                if (series.count(category, minute) > 0) {
                    canvas.drawCircle(left + width * minute / 59,
                            top + height * (1f - (float) series.count(category, minute) / maximum),
                            2.5f * density, paint);
                }
            }
        }
    }
}
