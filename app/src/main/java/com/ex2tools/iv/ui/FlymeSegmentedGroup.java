package com.ex2tools.iv.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import androidx.core.widget.TextViewCompat;

import com.ex2tools.iv.R;
import com.google.android.material.button.MaterialButton;

public final class FlymeSegmentedGroup extends LinearLayout {

    public interface OnButtonCheckedListener {
        void onButtonChecked(FlymeSegmentedGroup group, int checkedId, boolean isChecked);
    }

    private OnButtonCheckedListener listener;
    private final Paint indicator;
    private final boolean tiles;
    private int checkedId = View.NO_ID;

    public FlymeSegmentedGroup(Context context) {
        this(context, null);
    }

    public FlymeSegmentedGroup(Context context, AttributeSet attrs) {
        super(context, attrs);
        TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.FlymeSegmentedGroup);
        boolean tabs = a.getBoolean(R.styleable.FlymeSegmentedGroup_navigationTabs, false);
        tiles = a.getBoolean(R.styleable.FlymeSegmentedGroup_twoColumnTiles, false);
        a.recycle();
        if (tabs) {
            indicator = new Paint(Paint.ANTI_ALIAS_FLAG);
            indicator.setColor(context.getColor(R.color.settings_accent));
        } else {
            indicator = null;
        }
        if (!tabs && !tiles) {
            setBackgroundResource(R.drawable.settings_panel);
            int inset = dp(4);
            setPadding(inset, inset, inset, inset);
        }
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        int gap = dp(indicator != null ? 50 : 4);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            LayoutParams lp = (LayoutParams) child.getLayoutParams();
            if (!tiles && i > 0) lp.setMarginStart(gap);
            child.setLayoutParams(lp);
            if (child instanceof MaterialButton) {
                MaterialButton button = (MaterialButton) child;
                button.setCheckable(true);
                button.setCornerRadius(dp(4));
                if (indicator != null) {
                    button.setPadding(0, 0, 0, 0);
                } else if (!tiles) {
                    button.setBackgroundTintList(getContext().getColorStateList(R.color.segment_fill));
                    button.setMaxLines(2);
                    TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(button, 16,
                            getChildCount() >= 4 ? 22 : 26, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                }
                button.setInsetTop(0);
                button.setInsetBottom(0);
                button.setMinWidth(0);
                button.setOnClickListener(v -> check(v.getId()));
            }
        }
    }

    // Keep the tiles in one selection group even when the last row is incomplete.
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (!tiles) {
            super.onMeasure(widthSpec, heightSpec);
            return;
        }
        int gap = dp(24);
        int width = resolveSize(dp(704), widthSpec);
        int tileWidth = Math.max(0, width - gap) / 2;
        int tileHeight = dp(104);
        int rows = (getChildCount() + 1) / 2;
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(tileWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(tileHeight, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(width, resolveSize(rows * tileHeight + Math.max(0, rows - 1) * gap, heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        if (!tiles) {
            super.onLayout(changed, left, top, right, bottom);
            return;
        }
        int gap = dp(24);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            int column = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1 - i % 2 : i % 2;
            int x = column * (child.getMeasuredWidth() + gap);
            int y = i / 2 * (child.getMeasuredHeight() + gap);
            child.layout(x, y, x + child.getMeasuredWidth(), y + child.getMeasuredHeight());
        }
    }

    public void check(int id) {
        if (checkedId == id) {
            updateChecks();
            return;
        }
        int previous = checkedId;
        checkedId = id;
        invalidate();
        updateChecks();
        if (listener != null) {
            if (previous != View.NO_ID) listener.onButtonChecked(this, previous, false);
            if (id != View.NO_ID) listener.onButtonChecked(this, id, true);
        }
    }

    public int getCheckedButtonId() {
        return checkedId;
    }

    public void addOnButtonCheckedListener(OnButtonCheckedListener listener) {
        this.listener = listener;
    }

    private void updateChecks() {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child instanceof MaterialButton) {
                boolean selected = child.getId() == checkedId;
                MaterialButton button = (MaterialButton) child;
                button.setChecked(selected);
                // Flyme drawable selectors use state_selected, MaterialButton uses state_checked.
                if (tiles) button.setSelected(selected);
                if (indicator != null) {
                    button.setTypeface(Typeface.create(
                            selected ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
                    if (selected && getParent() instanceof HorizontalScrollView) {
                        child.post(() -> {
                            if (button.isChecked()) button.requestRectangleOnScreen(
                                    new android.graphics.Rect(0, 0, child.getWidth(), child.getHeight()), true);
                        });
                    }
                }
            }
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (indicator == null || checkedId == View.NO_ID) return;
        View selected = findViewById(checkedId);
        if (selected == null || selected.getVisibility() != VISIBLE) return;
        float center = (selected.getLeft() + selected.getRight()) / 2f;
        canvas.drawRoundRect(center - dp(32), getHeight() - dp(5), center + dp(32),
                getHeight(), dp(2), dp(2), indicator);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
