package com.ex2tools.iv.split;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.status.StatusIconService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs the split-screen divider overlay and the selection panel. */
public final class SplitScreenService extends Service implements SplitPanel.Host {

    public static final String ACTION_SHOW_PANEL = "com.ex2tools.iv.split.SHOW_PANEL";

    private static volatile SplitScreenService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private WindowManager windowManager;
    private SplitPanel panel;
    /** Transparent TYPE_DOCK_DIVIDER window registered with WMS (no touch). */
    private View dockDividerWindow;
    private WindowManager.LayoutParams dockDividerLp;
    /** Visual + touch overlay positioned exactly on the boundary. */
    private DividerHandle dividerView;
    private WindowManager.LayoutParams dividerLp;
    private volatile boolean busy;
    private volatile boolean destroyed;
    private volatile boolean iconActive;
    private boolean activeEstablished;
    private boolean appliedRatio;
    private boolean dragging;
    private volatile int primaryStackId = -1;
    private volatile int primaryRight = -1;
    private volatile int overlapPx = -1;
    private float dragOffset;
    private long suppressSyncUntil;
    private final Object resizeLock = new Object();
    private int pendingResizeTarget = -1;
    private boolean resizeRunning;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            try {
                pollOnce();
            } catch (Throwable t) {
                LogStore.add(SplitScreenService.this, "split poll failed: " + t);
            }
            if (!destroyed) main.postDelayed(this, 400L);
        }
    };

    public static void showPanel(Context c) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, SplitScreenService.class).setAction(ACTION_SHOW_PANEL));
        } catch (Throwable t) {
            LogStore.add(c, "split service start failed: " + t);
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, SplitScreenService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        startForeground(NotificationHelper.ID_SPLIT, NotificationHelper.splitScreen(this));
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        iconActive = SplitScreenController.isSplitActive(this);
        main.post(poll);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_SHOW_PANEL.equals(action)) togglePanel();
        return START_STICKY;
    }

    private void togglePanel() {
        if (panel != null && panel.isShowing()) {
            panel.dismiss();
            panel = null;
            return;
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            LogStore.add(this, "split panel: overlay permission missing");
            Toast.makeText(this, R.string.split_open_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        panel = new SplitPanel(this, this);
        try {
            panel.show();
        } catch (Throwable t) {
            LogStore.add(this, "split panel failed: " + t);
            panel = null;
        }
    }

    private void pollOnce() {
        SplitScreenController.State st = SplitScreenController.readState();
        if (busy) return;
        if (st.active) {
            primaryStackId = st.primaryStackId;
            if (!dragging) primaryRight = st.leftBounds.right;
            int overlap = st.leftBounds.right - st.rightBounds.left;
            if (overlap > 0 && overlap <= 120) overlapPx = overlap;
            else if (overlapPx <= 0) overlapPx = dp(18);
            if (!activeEstablished) {
                activeEstablished = true;
                appliedRatio = false;
            }
            int boundary = st.rightBounds.left;
            if (boundary <= 0) boundary = Math.round((st.leftBounds.right + st.rightBounds.left) / 2f);
            if (boundary <= 0) boundary = SplitScreenController.screenWidth(this) / 2;
            if (!appliedRatio) {
                appliedRatio = true;
                int sw = SplitScreenController.screenWidth(this);
                int targetBoundary = Math.round(sw * Prefs.splitRatio(this));
                int targetPrimaryRight = targetBoundary + overlapPx;
                if (Math.abs(st.leftBounds.right - targetPrimaryRight) > 2) {
                    requestResize(targetPrimaryRight);
                }
            }
            showOrUpdateDivider(st, boundary);
        } else {
            primaryStackId = -1;
            primaryRight = -1;
            activeEstablished = false;
            appliedRatio = false;
            hideDivider();
        }
        if (st.hasSplitStacks() && SplitScreenController.isHomeForeground(this)) {
            LogStore.add(this, "split: home foreground, collapsing");
            collapseAsync(false);
            return;
        }
        updateIcon(st.active);
        if (!st.active && !st.hasSplitStacks() && panel == null && !busy) {
            stopSelf();
        }
    }

    private void updateIcon(boolean active) {
        if (iconActive == active) return;
        iconActive = active;
        if (Prefs.statusSplit(this)) StatusIconService.refresh(this);
    }

    /**
     * SystemUI's built-in Divider component is not started on this ROM, so
     * WMS DockedStackDividerController.mWindow stays null and NPEs on split
     * layout. Register a transparent TYPE_DOCK_DIVIDER (2034) window with the
     * same layout params SystemUI uses; it stays non-touchable.
     */
    private void ensureDockDividerWindow() {
        if (dockDividerWindow != null || windowManager == null) return;
        if (!android.provider.Settings.canDrawOverlays(this)) {
            LogStore.add(this, "split divider: overlay permission missing");
            return;
        }
        View view = new View(this);
        view.setBackgroundColor(Color.TRANSPARENT);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                dp(56), WindowManager.LayoutParams.MATCH_PARENT,
                2034, 545521704 | 0x10, PixelFormat.TRANSLUCENT);
        lp.token = new Binder();
        lp.setTitle("DockedStackDivider");
        try {
            java.lang.reflect.Field f = WindowManager.LayoutParams.class
                    .getField("privateFlags");
            f.setInt(lp, f.getInt(lp) | 64);
        } catch (Throwable ignored) {
        }
        lp.layoutInDisplayCutoutMode = 1;
        view.setSystemUiVisibility(1792);
        try {
            windowManager.addView(view, lp);
            dockDividerWindow = view;
            dockDividerLp = lp;
            LogStore.add(this, "split: dock divider window registered");
        } catch (Throwable t) {
            LogStore.add(this, "split: dock divider add failed: " + t);
        }
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) {
            int value = getResources().getDimensionPixelSize(id);
            if (value > 0) return value;
        }
        return dp(48);
    }

    private int navBarHeight() {
        int id = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        if (id > 0) {
            int value = getResources().getDimensionPixelSize(id);
            if (value > 0) return value;
        }
        return dp(48);
    }

    private void ensureTouchOverlay(int boundary) {
        if (windowManager == null) return;
        if (dividerView != null) {
            if (dividerView.getVisibility() != View.VISIBLE) {
                dividerView.setVisibility(View.VISIBLE);
            }
            if (!dragging && !isResizeBusy() && System.currentTimeMillis() >= suppressSyncUntil) {
                int targetX = boundary - dividerLp.width / 2;
                if (Math.abs(dividerLp.x - targetX) > 1) {
                    dividerLp.x = targetX;
                    try {
                        windowManager.updateViewLayout(dividerView, dividerLp);
                    } catch (Throwable ignored) {
                    }
                }
            }
            return;
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            LogStore.add(this, "split divider: overlay permission missing");
            return;
        }
        int width = dp(56);
        // DisplayMetrics.heightPixels is the app area height (already excludes
        // the car navigation/dock bar), but still includes the status bar.
        int appBottom = SplitScreenController.screenHeight(this);
        int top = Math.min(statusBarHeight(), Math.max(0, appBottom - dp(120)));
        int bottom = Math.max(top + dp(120), appBottom);
        dividerView = new DividerHandle(this);
        dividerLp = new WindowManager.LayoutParams(
                width, bottom - top,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        dividerLp.gravity = Gravity.TOP | Gravity.START;
        dividerLp.y = top;
        dividerLp.x = boundary - width / 2;
        dividerView.setTouchListener(new DividerTouch());
        try {
            windowManager.addView(dividerView, dividerLp);
            LogStore.add(this, "split: divider overlay added x=" + boundary
                    + " y=" + top + " h=" + (bottom - top));
        } catch (Throwable t) {
            LogStore.add(this, "split: divider overlay add failed: " + t);
            dividerView = null;
            dividerLp = null;
        }
    }

    private boolean isResizeBusy() {
        synchronized (resizeLock) {
            return resizeRunning || pendingResizeTarget >= 0;
        }
    }

    private void showOrUpdateDivider(SplitScreenController.State st, int boundary) {
        if (windowManager == null) return;
        ensureDockDividerWindow();
        ensureTouchOverlay(boundary);
    }

    private void hideDivider() {
        dragging = false;
        if (dividerView != null && windowManager != null) {
            try {
                windowManager.removeView(dividerView);
            } catch (Throwable ignored) {
            }
        }
        dividerView = null;
        dividerLp = null;
        if (dockDividerWindow != null && windowManager != null) {
            try {
                windowManager.removeView(dockDividerWindow);
            } catch (Throwable ignored) {
            }
        }
        dockDividerWindow = null;
        dockDividerLp = null;
    }

    private void moveOverlayTo(int boundary) {
        if (dividerView == null || dividerLp == null || windowManager == null) return;
        int targetX = boundary - dividerLp.width / 2;
        if (dividerLp.x == targetX) return;
        dividerLp.x = targetX;
        try {
            windowManager.updateViewLayout(dividerView, dividerLp);
        } catch (Throwable ignored) {
        }
    }

    private class DividerTouch implements View.OnTouchListener {
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            if (dividerLp == null) return false;
            int sw = SplitScreenController.screenWidth(SplitScreenService.this);
            int minBoundary = Math.round(sw * 0.25f);
            int maxBoundary = Math.round(sw * 0.75f);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    dragging = true;
                    float handleCenter = dividerLp.x + dividerLp.width / 2f;
                    dragOffset = event.getRawX() - handleCenter;
                    if (dividerView != null) dividerView.setHighlight(true);
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (!dragging) return true;
                    int boundary = Math.round(event.getRawX() - dragOffset);
                    boundary = Math.max(minBoundary, Math.min(maxBoundary, boundary));
                    primaryRight = boundary + Math.max(overlapPx, 1);
                    requestResize(primaryRight);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (dragging) {
                        dragging = false;
                        int boundary;
                        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                            boundary = Math.round(event.getRawX() - dragOffset);
                        } else if (dividerLp != null) {
                            boundary = dividerLp.x + dividerLp.width / 2;
                        } else {
                            boundary = sw / 2;
                        }
                        boundary = Math.max(minBoundary, Math.min(maxBoundary, boundary));
                        primaryRight = boundary + Math.max(overlapPx, 1);
                        requestResize(primaryRight);
                        suppressSyncUntil = System.currentTimeMillis() + 500L;
                        if (dividerView != null) dividerView.setHighlight(false);
                        if (sw > 0) {
                            Prefs.setSplitRatio(SplitScreenService.this,
                                    boundary / (float) sw);
                        }
                        LogStore.add(SplitScreenService.this,
                                "split: divider moved boundary=" + boundary);
                    }
                    return true;
                }
                default:
                    return false;
            }
        }
    }

    /** Coalesce drag resize requests so a fast swipe never queues a backlog. */
    private void requestResize(int targetPrimaryRight) {
        synchronized (resizeLock) {
            pendingResizeTarget = targetPrimaryRight;
            if (resizeRunning) return;
            resizeRunning = true;
        }
        executor.execute(this::drainResize);
    }

    private void drainResize() {
        while (true) {
            final int target;
            synchronized (resizeLock) {
                target = pendingResizeTarget;
                pendingResizeTarget = -1;
                if (target < 0) {
                    resizeRunning = false;
                    return;
                }
            }
            int stackId = primaryStackId;
            if (stackId < 0) continue;
            SplitScreenController.resizePrimary(getApplicationContext(), stackId,
                    target, SplitScreenController.screenHeight(this));
            int overlap = overlapPx;
            if (overlap <= 0) overlap = dp(18);
            final int boundary = target - overlap;
            main.post(() -> {
                if (!destroyed) moveOverlayTo(boundary);
            });
        }
    }

    private void openPairAsync(final String left, final String right) {
        if (busy) return;
        busy = true;
        // Register the TYPE_DOCK_DIVIDER window before creating split stacks,
        // otherwise WMS throws NullPointerException in getTouchRegion().
        ensureDockDividerWindow();
        activeEstablished = false;
        appliedRatio = false;
        final Context app = getApplicationContext();
        executor.execute(() -> {
            SplitScreenController.Result result = SplitScreenController.openPair(app, left, right);
            if (result.ok) Prefs.setSplitLastPair(app, left, right);
            final boolean ok = result.ok;
            final String message = result.message;
            main.post(() -> {
                busy = false;
                if (!ok) {
                    LogStore.add(SplitScreenService.this, "split open failed: " + message);
                    Toast.makeText(SplitScreenService.this, R.string.split_open_failed,
                            Toast.LENGTH_SHORT).show();
                }
                iconActive = SplitScreenController.isSplitActive(SplitScreenService.this);
                if (Prefs.statusSplit(SplitScreenService.this)) {
                    StatusIconService.refresh(SplitScreenService.this);
                }
                main.removeCallbacks(poll);
                main.post(poll);
            });
        });
    }

    private void collapseAsync(final boolean goHome) {
        if (busy) return;
        busy = true;
        final Context app = getApplicationContext();
        executor.execute(() -> {
            if (goHome) SplitScreenController.collapseToHome(app);
            else SplitScreenController.collapse(app);
            main.post(() -> {
                busy = false;
                hideDivider();
                activeEstablished = false;
                appliedRatio = false;
                iconActive = false;
                if (Prefs.statusSplit(SplitScreenService.this)) {
                    StatusIconService.refresh(SplitScreenService.this);
                }
                main.removeCallbacks(poll);
                main.post(poll);
            });
        });
    }

    @Override
    public void onOpenPair(String left, String right) {
        openPairAsync(left, right);
    }

    @Override
    public void onCollapse() {
        collapseAsync(true);
    }

    @Override
    public void onDismissed() {
        panel = null;
        main.removeCallbacks(poll);
        main.post(poll);
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        if (panel != null) {
            panel.dismiss();
            panel = null;
        }
        hideDivider();
        executor.shutdownNow();
        instance = null;
        stopForeground(true);
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private final class DividerHandle extends View {
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pill = new RectF();
        private boolean highlight;

        DividerHandle(Context context) {
            super(context);
            linePaint.setColor(Color.argb(90, 255, 255, 255));
            linePaint.setStrokeWidth(dp(1));
            pillPaint.setColor(Color.argb(220, 31, 36, 42));
            dotPaint.setColor(Color.WHITE);
        }

        void setHighlight(boolean value) {
            if (highlight == value) return;
            highlight = value;
            dotPaint.setColor(value ? Color.rgb(0, 188, 212) : Color.WHITE);
            pillPaint.setColor(value ? Color.argb(240, 31, 36, 42)
                    : Color.argb(220, 31, 36, 42));
            invalidate();
        }

        void setTouchListener(OnTouchListener listener) {
            setOnTouchListener(listener);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            canvas.drawLine(cx, 0, cx, getHeight(), linePaint);
            float pillW = dp(12);
            float pillH = dp(72);
            pill.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f);
            canvas.drawRoundRect(pill, pillW / 2f, pillW / 2f, pillPaint);
            float r = dp(2);
            float step = dp(10);
            canvas.drawCircle(cx, cy - step, r, dotPaint);
            canvas.drawCircle(cx, cy, r, dotPaint);
            canvas.drawCircle(cx, cy + step, r, dotPaint);
        }
    }
}
