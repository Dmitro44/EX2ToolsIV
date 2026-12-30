package com.ex2tools.iv.journey;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.ex2tools.iv.R;

/** Тонкая полоска диапазона заряда (например, 32 → 81 %) внутри карточки зарядки. */
public final class ChargeBarView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private double startPct = Double.NaN;
    private double endPct = Double.NaN;

    public ChargeBarView(Context context) {
        this(context, null);
    }

    public ChargeBarView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        trackPaint.setColor(context.getColor(R.color.overview_track));
        fillPaint.setColor(context.getColor(R.color.flyme_blue));
    }

    public void setRange(double start, double end) {
        startPct = Math.max(0.0, Math.min(100.0, start));
        endPct = Math.max(0.0, Math.min(100.0, end));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float barH = Math.min(dp(5), h);
        float top = (h - barH) / 2f;
        float radius = barH / 2f;
        rect.set(0, top, w, top + barH);
        canvas.drawRoundRect(rect, radius, radius, trackPaint);
        if (!Double.isFinite(startPct) || !Double.isFinite(endPct)) return;
        float a = (float) (Math.min(startPct, endPct) / 100.0 * w);
        float b = (float) (Math.max(startPct, endPct) / 100.0 * w);
        if (b - a < dp(2)) b = Math.min(w, a + dp(2));
        if (b <= a) return;
        rect.set(a, top, b, top + barH);
        canvas.drawRoundRect(rect, radius, radius, fillPaint);
    }

    private float dp(int value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
