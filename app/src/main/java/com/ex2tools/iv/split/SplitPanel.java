package com.ex2tools.iv.split;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.apps.InstalledApp;
import com.ex2tools.iv.ui.FlymePress;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

/** Overlay panel for choosing/replacing the two split-screen applications. */
public final class SplitPanel {

    public interface Host {
        void onOpenPair(String left, String right);
        void onCollapse();
        void onDismissed();
    }

    private static final long APPS_CACHE_MS = 30_000L;
    private static List<InstalledApp> cachedApps;
    private static long cachedAt;

    private final Context context;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private boolean showing;
    private boolean active;
    private String selectedLeft = "";
    private String selectedRight = "";
    private boolean pickerLeft;
    private boolean pickerOpen;
    private boolean loadingApps;

    private TextView subtitle;
    private LinearLayout mainSection;
    private View slotLeft;
    private View slotRight;
    private ImageView slotLeftIcon;
    private ImageView slotRightIcon;
    private TextView slotLeftLabel;
    private TextView slotRightLabel;
    private TextView slotLeftSide;
    private TextView slotRightSide;
    private TextView hint;
    private MaterialButton swap;
    private MaterialButton collapse;
    private MaterialButton openButton;
    private LinearLayout pickerSection;
    private TextView pickerTitle;
    private ProgressBar pickerLoading;
    private ScrollView pickerScroll;
    private LinearLayout pickerGrid;
    private MaterialButton pickerBack;

    public SplitPanel(Context context, Host host) {
        this.context = context;
        this.host = host;
    }

    public boolean isShowing() {
        return showing && dialog != null && dialog.isShowing();
    }

    public void show() {
        dialog = new Dialog(context, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_split_panel);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.35f);
            window.setGravity(Gravity.CENTER);
            int sw = context.getResources().getDisplayMetrics().widthPixels;
            int sh = context.getResources().getDisplayMetrics().heightPixels;
            int w = Math.min(dp(900), (int) (sw * 0.66f));
            int h = Math.min(dp(620), sh - dp(70));
            window.setLayout(w, h);
        }
        dialog.setOnDismissListener(d -> {
            showing = false;
            dialog = null;
            host.onDismissed();
        });

        ImageButton close = dialog.findViewById(R.id.splitClose);
        close.setOnClickListener(v -> dismiss());
        subtitle = dialog.findViewById(R.id.splitPanelSubtitle);
        mainSection = dialog.findViewById(R.id.splitMainSection);
        slotLeft = dialog.findViewById(R.id.splitSlotLeft);
        slotRight = dialog.findViewById(R.id.splitSlotRight);
        slotLeftIcon = dialog.findViewById(R.id.splitSlotLeftIcon);
        slotRightIcon = dialog.findViewById(R.id.splitSlotRightIcon);
        slotLeftLabel = dialog.findViewById(R.id.splitSlotLeftLabel);
        slotRightLabel = dialog.findViewById(R.id.splitSlotRightLabel);
        slotLeftSide = dialog.findViewById(R.id.splitSlotLeftSide);
        slotRightSide = dialog.findViewById(R.id.splitSlotRightSide);
        hint = dialog.findViewById(R.id.splitHint);
        swap = dialog.findViewById(R.id.splitSwap);
        collapse = dialog.findViewById(R.id.splitCollapse);
        openButton = dialog.findViewById(R.id.splitOpenButton);
        pickerSection = dialog.findViewById(R.id.splitPickerSection);
        pickerTitle = dialog.findViewById(R.id.splitPickerTitle);
        pickerLoading = dialog.findViewById(R.id.splitPickerLoading);
        pickerScroll = dialog.findViewById(R.id.splitPickerScroll);
        pickerGrid = dialog.findViewById(R.id.splitPickerGrid);
        pickerBack = dialog.findViewById(R.id.splitPickerBack);

        FlymePress.bind(swap);
        FlymePress.bind(collapse);
        FlymePress.bind(openButton);
        FlymePress.bind(pickerBack);

        slotLeft.setOnClickListener(v -> showPicker(true));
        slotRight.setOnClickListener(v -> showPicker(false));
        swap.setOnClickListener(v -> onSwap());
        collapse.setOnClickListener(v -> {
            dismiss();
            host.onCollapse();
        });
        openButton.setOnClickListener(v -> {
            if (canOpenSelected()) {
                dismiss();
                host.onOpenPair(selectedLeft, selectedRight);
            }
        });
        pickerBack.setOnClickListener(v -> renderMain());

        SplitScreenController.State state = SplitScreenController.readState();
        active = state.active;
        if (active) {
            selectedLeft = state.leftPackage == null ? "" : state.leftPackage;
            selectedRight = state.rightPackage == null ? "" : state.rightPackage;
        } else {
            String l = Prefs.splitLastLeft(context);
            String r = Prefs.splitLastRight(context);
            selectedLeft = available(l) ? l : "";
            selectedRight = available(r) ? r : "";
        }
        renderMain();
        showing = true;
        dialog.show();
    }

    public void dismiss() {
        showing = false;
        Dialog d = dialog;
        if (d != null) {
            try {
                d.dismiss();
            } catch (Throwable ignored) {
            }
        }
        dialog = null;
    }

    private boolean available(String pkg) {
        return pkg != null && !pkg.isEmpty()
                && SplitScreenController.launchIntent(context, pkg) != null;
    }

    private boolean canOpenSelected() {
        return available(selectedLeft) && available(selectedRight)
                && !selectedLeft.equals(selectedRight);
    }

    private void renderMain() {
        if (dialog == null) return;
        pickerOpen = false;
        mainSection.setVisibility(View.VISIBLE);
        pickerSection.setVisibility(View.GONE);
        subtitle.setText(active ? R.string.split_active_hint : R.string.split_hint);
        slotLeftSide.setText(R.string.split_left);
        slotRightSide.setText(R.string.split_right);
        bindSlot(slotLeftIcon, slotLeftLabel, selectedLeft);
        bindSlot(slotRightIcon, slotRightLabel, selectedRight);

        if (active) {
            hint.setText(R.string.split_active_hint);
            hint.setVisibility(View.VISIBLE);
            swap.setVisibility(View.VISIBLE);
            collapse.setVisibility(View.VISIBLE);
            openButton.setVisibility(View.GONE);
        } else {
            boolean two = available(selectedLeft) && available(selectedRight);
            String lastL = Prefs.splitLastLeft(context);
            String lastR = Prefs.splitLastRight(context);
            boolean sameAsLast = two && selectedLeft.equals(lastL) && selectedRight.equals(lastR);
            if (sameAsLast) {
                hint.setText(context.getString(R.string.split_open_last,
                        SplitScreenController.labelFor(context, selectedLeft),
                        SplitScreenController.labelFor(context, selectedRight)));
                hint.setVisibility(View.VISIBLE);
            } else {
                hint.setVisibility(View.GONE);
            }
            swap.setVisibility(two ? View.VISIBLE : View.GONE);
            collapse.setVisibility(View.GONE);
            openButton.setVisibility(two ? View.VISIBLE : View.GONE);
            openButton.setEnabled(two && canOpenSelected());
        }
    }

    private void bindSlot(ImageView icon, TextView label, String pkg) {
        if (available(pkg)) {
            Drawable d = SplitScreenController.iconFor(context, pkg);
            icon.setImageDrawable(d);
            icon.setVisibility(View.VISIBLE);
            label.setText(SplitScreenController.labelFor(context, pkg));
            label.setAlpha(1f);
        } else {
            icon.setImageDrawable(null);
            icon.setVisibility(View.GONE);
            label.setText(R.string.split_slot_empty);
            label.setAlpha(0.65f);
        }
    }

    private void onSwap() {
        if (!canOpenSelected()) return;
        String tmp = selectedLeft;
        selectedLeft = selectedRight;
        selectedRight = tmp;
        if (active) {
            dismiss();
            host.onOpenPair(selectedLeft, selectedRight);
        } else {
            renderMain();
        }
    }

    private void showPicker(boolean left) {
        if (dialog == null) return;
        pickerLeft = left;
        pickerOpen = true;
        mainSection.setVisibility(View.GONE);
        pickerSection.setVisibility(View.VISIBLE);
        pickerTitle.setText(left ? R.string.split_choose_left : R.string.split_choose_right);
        ensureApps();
    }

    private void ensureApps() {
        long now = System.currentTimeMillis();
        if (cachedApps != null && now - cachedAt < APPS_CACHE_MS) {
            populateGrid(cachedApps);
            return;
        }
        loadingApps = true;
        pickerLoading.setVisibility(View.VISIBLE);
        pickerScroll.setVisibility(View.GONE);
        pickerGrid.removeAllViews();
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            final List<InstalledApp> list;
            try {
                list = SplitScreenController.loadSplitApps(app);
            } catch (Throwable t) {
                LogStore.add(app, "split: load apps failed: " + t);
                main.post(() -> {
                    loadingApps = false;
                    if (pickerLoading != null) pickerLoading.setVisibility(View.GONE);
                });
                return;
            }
            main.post(() -> {
                loadingApps = false;
                cachedApps = list;
                cachedAt = System.currentTimeMillis();
                if (showing && pickerOpen && dialog != null) populateGrid(list);
            });
        }, "split-apps").start();
    }

    private void populateGrid(List<InstalledApp> apps) {
        if (pickerLoading == null || pickerGrid == null) return;
        loadingApps = false;
        pickerLoading.setVisibility(View.GONE);
        pickerGrid.removeAllViews();
        if (apps == null || apps.isEmpty()) {
            pickerScroll.setVisibility(View.GONE);
            TextView empty = new TextView(context);
            empty.setText(R.string.split_no_apps);
            empty.setTextColor(context.getColor(R.color.flyme_label_level2));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(36), 0, 0);
            pickerGrid.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        pickerScroll.setVisibility(View.VISIBLE);
        LinearLayout row = null;
        for (InstalledApp app : apps) {
            if (row == null || row.getChildCount() >= 4) {
                row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rp.topMargin = dp(4);
                rp.bottomMargin = dp(4);
                pickerGrid.addView(row, rp);
            }
            row.addView(appTile(app), tileParams());
            if (row.getChildCount() == 4) row = null;
        }
        if (row != null) {
            while (row.getChildCount() < 4) {
                Space spacer = new Space(context);
                row.addView(spacer, tileParams());
            }
        }
    }

    private LinearLayout.LayoutParams tileParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = dp(4);
        lp.setMarginStart(m);
        lp.setMarginEnd(m);
        return lp;
    }

    private View appTile(InstalledApp app) {
        LinearLayout tile = new LinearLayout(context);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setMinimumHeight(dp(124));
        tile.setPadding(dp(8), dp(10), dp(8), dp(10));
        tile.setBackgroundResource(R.drawable.bg_journey_card);
        tile.setClickable(true);
        tile.setFocusable(true);

        ImageView icon = new ImageView(context);
        icon.setImageDrawable(app.icon);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        tile.addView(icon, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView label = new TextView(context);
        label.setText(app.label);
        label.setTextColor(context.getColor(R.color.flyme_label_level1));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        tile.addView(label, lp);

        tile.setOnClickListener(v -> onAppPicked(app.packageName));
        return tile;
    }

    private void onAppPicked(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        if (pickerLeft) selectedLeft = pkg;
        else selectedRight = pkg;
        if (active) {
            if (selectedLeft.equals(selectedRight)) {
                return;
            }
            dismiss();
            host.onOpenPair(selectedLeft, selectedRight);
            return;
        }
        if (!available(selectedLeft) || !available(selectedRight)) {
            showPicker(!available(selectedLeft));
            return;
        }
        if (selectedLeft.equals(selectedRight)) {
            showPicker(pickerLeft);
            return;
        }
        dismiss();
        host.onOpenPair(selectedLeft, selectedRight);
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
