package com.ex2tools.iv.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.R;

/**
 * Glass-style traction battery with a liquid fill, semantic colors and an optional
 * pulsing charging bolt.
 */
public final class BatteryLevelView extends View {

    private final Paint glassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boltPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boltGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF body = new RectF();
    private final RectF terminal = new RectF();
    private final Path bodyPath = new Path();
    private final Path fillPath = new Path();
    private final Path boltPath = new Path();

    private final RectF highlight = new RectF();
    private float gradientLevel = -1;
    private float shownLevel;
    private float targetLevel;
    private float wavePhase;
    private float pulse = 1f;
    private boolean charging;

    private ValueAnimator levelAnimator;
    private ValueAnimator waveAnimator;
    private ValueAnimator pulseAnimator;

    public BatteryLevelView(Context context) {
        this(context, null);
    }

    public BatteryLevelView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public BatteryLevelView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glassPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(2f));
        fillPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setStyle(Paint.Style.FILL);
        boltPaint.setStyle(Paint.Style.FILL);
        boltGlowPaint.setStyle(Paint.Style.FILL);
        setContentDescription(context.getString(R.string.overview_battery));
    }

    public void setLevel(int level) {
        int next = Math.max(0, Math.min(100, level));
        if (next == (int) targetLevel) return;
        targetLevel = next;
        if (levelAnimator != null) levelAnimator.cancel();
        if (!canAnimate()) {
            shownLevel = targetLevel;
            invalidate();
            return;
        }
        updateMotion();
        levelAnimator = ValueAnimator.ofFloat(shownLevel, targetLevel);
        levelAnimator.setDuration(600L);
        levelAnimator.setInterpolator(new DecelerateInterpolator());
        levelAnimator.addUpdateListener(a -> {
            shownLevel = (float) a.getAnimatedValue();
            invalidate();
        });
        levelAnimator.start();
    }

    public void setCharging(boolean value) {
        if (charging == value) return;
        charging = value;
        updateMotion();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredWidth = (int) dp(120f);
        int desiredHeight = (int) dp(200f);
        setMeasuredDimension(
                resolveSize(desiredWidth, widthMeasureSpec),
                resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        gradientLevel = -1;
        float pad = dp(5f);
        float terminalHeight = dp(9f);
        float terminalWidth = Math.max(dp(24f), w * 0.32f);
        float top = pad + terminalHeight + dp(5f);

        body.set(pad, top, w - pad, h - pad);
        bodyPath.reset();
        bodyPath.addRoundRect(body, dp(10f), dp(10f), Path.Direction.CW);

        float cx = body.centerX();
        terminal.set(cx - terminalWidth / 2f, pad, cx + terminalWidth / 2f,
                pad + terminalHeight);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (body.isEmpty()) return;

        int stroke = ContextCompat.getColor(getContext(), R.color.flyme_label_level4);
        strokePaint.setColor(stroke);
        strokePaint.setAlpha(108);

        // Terminal
        glassPaint.setColor(0x33FFFFFF);
        canvas.drawRoundRect(terminal, dp(3f), dp(3f), glassPaint);
        canvas.drawRoundRect(terminal, dp(3f), dp(3f), strokePaint);

        // Glass body
        glassPaint.setColor(0x2EFFFFFF);
        canvas.drawRoundRect(body, dp(10f), dp(10f), glassPaint);

        // Liquid
        float levelHeight = body.height() * (shownLevel / 100f);
        if (levelHeight > 0f) {
            float top = body.bottom - levelHeight;
            fillPath.reset();
            fillPath.moveTo(body.left, top);
            int steps = 24;
            float amp = Math.min(dp(charging ? 3f : 1.8f),
                    Math.min(levelHeight, body.height() - levelHeight) * 0.35f);
            for (int i = 0; i <= steps; i++) {
                float x = body.left + body.width() * i / steps;
                float y = top + (float) Math.sin(wavePhase + i * 0.55f) * amp;
                fillPath.lineTo(x, y);
            }
            fillPath.lineTo(body.right, body.bottom);
            fillPath.lineTo(body.left, body.bottom);
            fillPath.close();

            // The liquid surface moves every frame. The gradient changes only with SOC.
            if (gradientLevel != shownLevel) {
                int[] colors = fillColors();
                fillPaint.setShader(new LinearGradient(body.left, top, body.right, body.bottom,
                        colors[0], colors[1], Shader.TileMode.CLAMP));
                gradientLevel = shownLevel;
            }

            canvas.save();
            canvas.clipPath(bodyPath);
            canvas.drawPath(fillPath, fillPaint);

            highlightPaint.setColor(0x33FFFFFF);
            highlight.set(
                    body.left + body.width() * 0.12f, top,
                    body.left + body.width() * 0.30f, body.bottom);
            canvas.clipPath(fillPath);
            canvas.drawRoundRect(highlight, dp(8f), dp(8f), highlightPaint);
            canvas.restore();
        }

        // Body outline on top of the liquid
        canvas.drawRoundRect(body, dp(10f), dp(10f), strokePaint);

        if (charging) drawBolt(canvas);
    }

    private int[] fillColors() {
        Context c = getContext();
        if (shownLevel < 20f) {
            return new int[]{0xFFFF8A8A, ContextCompat.getColor(c, R.color.danger)};
        }
        if (shownLevel >= 80f) {
            return new int[]{0xFF6FE0A5, ContextCompat.getColor(c, R.color.emerald)};
        }
        return new int[]{0xFF7CC4FF, ContextCompat.getColor(c, R.color.flyme_blue)};
    }

    private void drawBolt(Canvas canvas) {
        float cx = body.centerX();
        float cy = body.centerY();
        float h = body.height() * 0.42f;
        float w = body.width() * 0.42f;

        boltPath.reset();
        boltPath.moveTo(cx + w * 0.10f, cy - h * 0.50f);
        boltPath.lineTo(cx - w * 0.45f, cy + h * 0.05f);
        boltPath.lineTo(cx - w * 0.05f, cy + h * 0.05f);
        boltPath.lineTo(cx - w * 0.15f, cy + h * 0.50f);
        boltPath.lineTo(cx + w * 0.45f, cy - h * 0.10f);
        boltPath.lineTo(cx + w * 0.05f, cy - h * 0.10f);
        boltPath.close();

        canvas.save();
        canvas.scale(1.12f, 1.12f, cx, cy);
        boltGlowPaint.setColor(0x661368FB);
        boltGlowPaint.setAlpha((int) (0x66 * pulse));
        canvas.drawPath(boltPath, boltGlowPaint);
        canvas.restore();

        boltPaint.setColor(Color.WHITE);
        boltPaint.setAlpha((int) (255 * pulse));
        canvas.drawPath(boltPath, boltPaint);
    }

    private void startPulse() {
        if (pulseAnimator != null && pulseAnimator.isRunning()) return;
        pulseAnimator = ValueAnimator.ofFloat(0.55f, 1f);
        pulseAnimator.setDuration(900L);
        pulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnimator.addUpdateListener(a -> {
            pulse = (float) a.getAnimatedValue();
            invalidate();
        });
        pulseAnimator.start();
    }

    private void stopPulse() {
        if (pulseAnimator != null) {
            pulseAnimator.cancel();
            pulseAnimator = null;
        }
        pulse = 1f;
        invalidate();
    }

    private void startWave() {
        if (waveAnimator != null && waveAnimator.isRunning()) return;
        waveAnimator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
        waveAnimator.setDuration(4200L);
        waveAnimator.setInterpolator(new LinearInterpolator());
        waveAnimator.setRepeatCount(ValueAnimator.INFINITE);
        waveAnimator.addUpdateListener(a -> {
            wavePhase = (float) a.getAnimatedValue();
            invalidate();
        });
        waveAnimator.start();
    }

    private void stopWave() {
        if (waveAnimator != null) {
            waveAnimator.cancel();
            waveAnimator = null;
        }
    }

    private boolean canAnimate() {
        return isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE
                && ValueAnimator.areAnimatorsEnabled();
    }

    private void updateMotion() {
        if (!canAnimate()) {
            stopAnimators();
            return;
        }
        if (targetLevel > 0 && targetLevel < 100) startWave();
        else stopWave();
        if (charging) startPulse();
        else stopPulse();
    }

    private void stopAnimators() {
        stopWave();
        stopPulse();
        if (levelAnimator != null) {
            levelAnimator.cancel();
            levelAnimator = null;
            shownLevel = targetLevel;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateMotion();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimators();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateMotion();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateMotion();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
