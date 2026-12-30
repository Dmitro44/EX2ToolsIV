package com.ex2tools.iv.status;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.R;

/**
 * EX2ToolsIV status icons in the same fixed 72x72 box StarApps uses for its
 * top-bar bitmap icons. Colours stay neutral white (no battery/voltage colour
 * highlights); only the art already used by the app is drawn.
 */
final class StatusIconPainter {
    static final int BOX = 72;

    private static final int WHITE = Color.WHITE;
    private static final int SPLIT_ACTIVE = Color.rgb(0, 188, 212);
    private static final int CPU_HOT = Color.rgb(255, 138, 0);
    private static final int WIFI_DIM = Color.argb(70, 255, 255, 255);
    private static final int WIFI_OFF = Color.argb(140, 255, 255, 255);
    private static final int WIFI_SEARCH = Color.rgb(160, 160, 160);

    private StatusIconPainter() {
    }

    static Icon text(String main, String unit) {
        Bitmap bitmap = box();
        Canvas canvas = new Canvas(bitmap);
        Paint mainPaint = text(WHITE, false, 26f);
        Paint unitPaint = text(WHITE, false, 20f);

        String suffix = unit == null ? "" : unit;
        float mainWidth = mainPaint.measureText(main);
        float gap = suffix.isEmpty() ? 0f : 2f;
        float unitWidth = suffix.isEmpty() ? 0f : unitPaint.measureText(suffix);
        float total = mainWidth + gap + unitWidth;
        float maxWidth = BOX - 4f;
        float scale = total > maxWidth && total > 0f ? maxWidth / total : 1f;
        if (scale < 1f) {
            mainPaint.setTextSize(Math.max(8f, 26f * scale));
            unitPaint.setTextSize(Math.max(7f, 20f * scale));
            mainWidth = mainPaint.measureText(main);
            unitWidth = suffix.isEmpty() ? 0f : unitPaint.measureText(suffix);
            total = mainWidth + gap + unitWidth;
        }

        float left = (BOX - total) / 2f;
        Paint.FontMetrics metrics = mainPaint.getFontMetrics();
        float baseline = BOX / 2f - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(main, left, baseline, mainPaint);
        if (!suffix.isEmpty()) {
            canvas.drawText(suffix, left + mainWidth + gap, baseline, unitPaint);
        }
        return Icon.createWithBitmap(bitmap);
    }

    static Icon wifi(int level) {
        Bitmap bitmap = box();
        Canvas canvas = new Canvas(bitmap);
        int color = level == 0 ? WIFI_OFF : level == 1 ? WIFI_SEARCH : WHITE;
        int active = level == 3 ? 1 : level == 4 ? 2 : level == 5 ? 3 : level == 6 ? 4 : 0;
        boolean connected = level >= 3 && level <= 6;

        // StarApps draws every top-bar bitmap in the same 72x72 box with the
        // visible glyph capped around 34 px (BAR_BOX=72, BAR_GLYPH=34). Keep
        // this Wi-Fi arc inside that same inner footprint so it matches the
        // text/other status icons instead of filling the whole tile.
        Paint arc = stroke(color, 3.2f);
        arc.setStrokeCap(Paint.Cap.ROUND);
        float cx = 36f;
        float cy = 46f;
        canvas.drawCircle(cx, cy, 2.4f, fill(color));
        for (int i = 1; i < 5; i++) {
            float radius = 4.2f + i * 4.15f;
            Paint p = new Paint(arc);
            p.setColor(connected && i <= active ? color : WIFI_DIM);
            canvas.drawArc(new RectF(cx - radius, cy - radius, cx + radius, cy + radius),
                    220f, 100f, false, p);
        }
        return Icon.createWithBitmap(bitmap);
    }

    static Icon brightness(Context context, boolean brighter) {
        Bitmap bitmap = box();
        Canvas canvas = new Canvas(bitmap);
        Drawable symbol = ContextCompat.getDrawable(context,
                brighter ? R.drawable.status_brightness_moon : R.drawable.status_brightness_sun);
        if (symbol != null) {
            symbol = symbol.mutate();
            symbol.setTint(WHITE);
            symbol.setBounds(19, 19, 53, 53);
            symbol.draw(canvas);
        }
        return Icon.createWithBitmap(bitmap);
    }

    static Icon cpu(String load, String temp, boolean hotLoad, boolean hotTemp) {
        // Wide two-column tile like Tafi Auto: [CPU / load%] [CPU / temp°C].
        int width = 116;
        int height = BOX;
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint label = text(Color.argb(0xD9, 255, 255, 255), true, 15f);
        label.setTextAlign(Paint.Align.CENTER);
        Paint value = text(WHITE, true, 24f);
        value.setTextAlign(Paint.Align.CENTER);
        float col1 = width * 0.25f;
        float col2 = width * 0.75f;
        float maxCol = width * 0.46f;
        canvas.drawText("CPU", col1, 23f, label);
        canvas.drawText("CPU", col2, 23f, label);
        drawFitted(canvas, load == null ? "--%" : load, col1, 55f, value,
                hotLoad ? CPU_HOT : WHITE, maxCol);
        drawFitted(canvas, temp == null ? "--°C" : temp, col2, 55f, value,
                hotTemp ? CPU_HOT : WHITE, maxCol);
        return Icon.createWithBitmap(bitmap);
    }

    private static void drawFitted(Canvas canvas, String text, float cx, float baseline,
                                   Paint paint, int color, float maxWidth) {
        paint.setColor(color);
        float width = paint.measureText(text);
        float size = paint.getTextSize();
        if (width > maxWidth && width > 0f) {
            paint.setTextSize(Math.max(9f, size * maxWidth / width));
        }
        canvas.drawText(text, cx, baseline, paint);
        paint.setTextSize(size);
    }

    static Icon overlay(boolean hidden) {
        Bitmap bitmap = box();
        Canvas canvas = new Canvas(bitmap);
        Paint stroke = stroke(WHITE, 3f);
        canvas.drawOval(new RectF(13f, 26f, 59f, 46f), stroke);
        canvas.drawCircle(36f, 36f, 3.5f, fill(WHITE));
        if (hidden) {
            stroke.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(15f, 52f, 57f, 20f, stroke);
        }
        return Icon.createWithBitmap(bitmap);
    }

    static Icon split(boolean active) {
        Bitmap bitmap = box();
        Canvas canvas = new Canvas(bitmap);
        Paint stroke = stroke(active ? SPLIT_ACTIVE : WHITE, active ? 3.4f : 3.0f);
        canvas.drawRoundRect(new RectF(17f, 22f, 33f, 50f), 3f, 3f, stroke);
        canvas.drawRoundRect(new RectF(39f, 22f, 55f, 50f), 3f, 3f, stroke);
        if (active) {
            Paint dots = fill(SPLIT_ACTIVE);
            canvas.drawCircle(36f, 31f, 1.5f, dots);
            canvas.drawCircle(36f, 36f, 1.5f, dots);
            canvas.drawCircle(36f, 41f, 1.5f, dots);
        }
        return Icon.createWithBitmap(bitmap);
    }

    static Icon usb(boolean hidden) {
        Bitmap bitmap = box();
        Canvas canvas = new Canvas(bitmap);
        Paint text = text(WHITE, true, 22f);
        float width = text.measureText("USB");
        float left = (BOX - width) / 2f;
        Paint.FontMetrics metrics = text.getFontMetrics();
        float baseline = BOX / 2f - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText("USB", left, baseline, text);
        if (hidden) {
            Paint slash = stroke(WHITE, 4f);
            slash.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(14f, 54f, 58f, 18f, slash);
        }
        return Icon.createWithBitmap(bitmap);
    }

    static Icon transparent() {
        return Icon.createWithBitmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888));
    }

    private static Bitmap box() {
        return Bitmap.createBitmap(BOX, BOX, Bitmap.Config.ARGB_8888);
    }

    private static Paint fill(int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        return paint;
    }

    private static Paint stroke(int color, float width) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        return paint;
    }

    private static Paint text(int color, boolean medium, float size) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
        paint.setTextSize(size);
        return paint;
    }
}
