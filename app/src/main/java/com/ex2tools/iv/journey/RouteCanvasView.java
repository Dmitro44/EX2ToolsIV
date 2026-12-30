package com.ex2tools.iv.journey;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.ex2tools.iv.R;

import java.util.List;

/** Офлайн-отрисовка маршрута поездки полилинией (без карт и тайлов). */
public final class RouteCanvasView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private List<double[]> points;

    public RouteCanvasView(Context context) {
        super(context);
        init();
    }

    public RouteCanvasView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(4));
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Color.WHITE);
        textPaint.setColor(Color.parseColor("#B3FFFFFF"));
        textPaint.setTextSize(dp(16));
        textPaint.setTextAlign(Paint.Align.CENTER);
        setBackgroundResource(R.drawable.bg_overview_card);
    }

    public void setRoute(String encoded) {
        points = RouteTrack.decode(encoded);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (points == null || points.size() < 2) {
            canvas.drawText(getContext().getString(R.string.journey_no_route),
                    w / 2f, h / 2f, textPaint);
            return;
        }
        double minLat = Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        double minLon = Double.MAX_VALUE, maxLon = -Double.MAX_VALUE;
        for (double[] p : points) {
            minLat = Math.min(minLat, p[0]);
            maxLat = Math.max(maxLat, p[0]);
            minLon = Math.min(minLon, p[1]);
            maxLon = Math.max(maxLon, p[1]);
        }
        double midLatRad = Math.toRadians((minLat + maxLat) / 2.0);
        double cos = Math.max(0.2, Math.cos(midLatRad));
        double spanX = Math.max(1e-6, (maxLon - minLon) * cos);
        double spanY = Math.max(1e-6, maxLat - minLat);
        float pad = dp(24);
        float availW = w - pad * 2;
        float availH = h - pad * 2;
        float scale = (float) Math.min(availW / spanX, availH / spanY);
        float usedW = (float) (spanX * scale);
        float usedH = (float) (spanY * scale);
        float offX = (w - usedW) / 2f;
        float offY = (h - usedH) / 2f;
        box.set(pad, pad, w - pad, h - pad);
        Path path = new Path();
        float firstX = 0f, firstY = 0f, lastX = 0f, lastY = 0f;
        for (int i = 0; i < points.size(); i++) {
            double[] p = points.get(i);
            float x = offX + (float) ((p[1] - minLon) * cos * scale);
            float y = offY + (float) ((maxLat - p[0]) * scale);
            if (i == 0) {
                path.moveTo(x, y);
                firstX = x;
                firstY = y;
            } else {
                path.lineTo(x, y);
            }
            lastX = x;
            lastY = y;
        }
        canvas.drawPath(path, paint);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setStyle(Paint.Style.FILL);
        dot.setColor(Color.rgb(80, 220, 120));
        canvas.drawCircle(firstX, firstY, dp(6), dot);
        dot.setColor(Color.rgb(255, 138, 0));
        canvas.drawCircle(lastX, lastY, dp(6), dot);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
