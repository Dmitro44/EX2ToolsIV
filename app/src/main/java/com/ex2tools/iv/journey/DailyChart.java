package com.ex2tools.iv.journey;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import com.ex2tools.iv.R;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.List;

/** Daily totals for the same filtered records as the adjacent history. */
public final class DailyChart extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private double[] totals = new double[0];
    private double peak;

    public DailyChart(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        paint.setTextSize(getResources().getDimension(R.dimen.caption_size));
        paint.setTextAlign(Paint.Align.CENTER);
    }

    void showMonth(List<JSONObject> items, long now, int monthAgo, boolean charges) {
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(now);
        date.add(Calendar.MONTH, -monthAgo);
        totals = new double[date.getActualMaximum(Calendar.DAY_OF_MONTH)];
        peak = 0;
        for (JSONObject item : items) {
            double value = charges ? JourneyMath.added(item) : JourneyMath.optDouble(item, "km");
            if (!Double.isFinite(value) || value <= 0) continue;
            date.setTimeInMillis(JourneyMath.optLong(item, "startMs", 0));
            int i = date.get(Calendar.DAY_OF_MONTH) - 1;
            if (i < totals.length) peak = Math.max(peak, totals[i] += value);
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (totals.length == 0) return;
        float step = getWidth() / (float) totals.length;
        float baseline = getHeight() - paint.getTextSize() * 1.8f;
        for (int i = 0; i < totals.length; i++) {
            float x = (i + 0.5f) * step;
            boolean empty = totals[i] == 0;
            float height = empty ? 2 * density : Math.max(3 * density, (float) (baseline * totals[i] / peak));
            paint.setColor(getContext().getColor(empty ? R.color.flyme_label_level4 : R.color.settings_accent));
            canvas.drawRoundRect(x - step * .32f, baseline - height, x + step * .32f,
                    baseline, 2 * density, 2 * density, paint);
            if (i == 0 || i == 9 || i == 19 || i == totals.length - 1) {
                paint.setColor(getContext().getColor(R.color.flyme_label_level2));
                float left = Math.min(x, getWidth() - paint.getTextSize() * .65f);
                canvas.drawText(String.valueOf(i + 1), left, getHeight() - paint.descent(), paint);
            }
        }
    }
}
