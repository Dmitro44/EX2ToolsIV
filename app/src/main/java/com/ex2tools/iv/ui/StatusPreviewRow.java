package com.ex2tools.iv.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ex2tools.iv.R;

/** Status-bar setting row: [switch] [live icon preview] [title / description]. */
public final class StatusPreviewRow extends LinearLayout {

    private final FlymeSwitch toggle;
    private final ImageView previewIcon;
    private final TextView previewText;
    private final TextView title;
    private final TextView description;

    public StatusPreviewRow(Context context) {
        this(context, null);
    }

    public StatusPreviewRow(Context context, android.util.AttributeSet attrs) {
        super(context, attrs);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(dp(104));
        setPadding(0, dp(8), 0, dp(8));

        toggle = new FlymeSwitch(context);
        toggle.setClickable(true);
        toggle.setFocusable(true);
        addView(toggle, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        FrameLayout box = new FrameLayout(context);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#CC1F242A"));
        bg.setCornerRadius(dp(12));
        box.setBackground(bg);
        LayoutParams boxParams = new LayoutParams(dp(72), dp(72));
        boxParams.setMarginStart(dp(18));
        boxParams.setMarginEnd(dp(18));
        addView(box, boxParams);

        previewIcon = new ImageView(context);
        previewIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewIcon.setPadding(dp(4), dp(4), dp(4), dp(4));
        box.addView(previewIcon, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        previewText = new TextView(context);
        previewText.setTextColor(Color.WHITE);
        previewText.setGravity(Gravity.CENTER);
        previewText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        previewText.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(15));
        previewText.setPadding(dp(4), dp(4), dp(4), dp(4));
        previewText.setVisibility(GONE);
        box.addView(previewText, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL);

        title = new TextView(context);
        title.setTextColor(context.getColor(R.color.flyme_label_level1));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(22));
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setMaxLines(2);
        texts.addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        description = new TextView(context);
        description.setTextColor(context.getColor(R.color.flyme_label_level2));
        description.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(19));
        description.setMaxLines(3);
        LayoutParams descParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        descParams.topMargin = dp(4);
        texts.addView(description, descParams);

        addView(texts, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
    }

    void setTitle(CharSequence value) {
        title.setText(value);
    }

    void setDescription(CharSequence value) {
        description.setText(value);
        description.setVisibility(value == null || value.length() == 0 ? GONE : VISIBLE);
    }

    void setChecked(boolean checked) {
        toggle.setChecked(checked);
    }

    boolean isChecked() {
        return toggle.isChecked();
    }

    void setOnCheckedChangeListener(CompoundButton.OnCheckedChangeListener listener) {
        toggle.setOnCheckedChangeListener(listener);
    }

    void setPreviewIcon(Icon icon) {
        if (icon == null) {
            previewIcon.setImageDrawable(null);
            return;
        }
        previewIcon.setImageDrawable(icon.loadDrawable(getContext()));
        previewIcon.setVisibility(VISIBLE);
        previewText.setVisibility(GONE);
    }

    void setPreviewText(CharSequence text) {
        previewIcon.setImageDrawable(null);
        previewIcon.setVisibility(GONE);
        previewText.setText(text);
        previewText.setVisibility(VISIBLE);
    }

    void setPreviewVisible(boolean visible) {
        previewIcon.setVisibility(visible && previewIcon.getDrawable() != null ? VISIBLE : GONE);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
