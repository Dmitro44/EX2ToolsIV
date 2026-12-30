package com.ex2tools.iv.ui;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import com.ex2tools.iv.R;
import com.ex2tools.iv.screenshot.ScreenshotButtonService;
import com.ex2tools.iv.tasks.TaskManagerButtonService;
import com.ex2tools.iv.widgets.OverlayWidgetService;

/**
 * Чёрный экран для протирки дисплея: 20 секунд сенсор не работает,
 * затем экран автоматически закрывается.
 */
public final class ScreenCleanActivity extends Activity {

    public static final int DURATION_SEC = 20;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView timer;
    private int remaining = DURATION_SEC;
    private boolean running;
    private boolean overlaysHidden;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (remaining <= 0) {
                finish();
                return;
            }
            if (timer != null) {
                timer.setText(getString(R.string.screen_clean_seconds, remaining));
            }
            remaining--;
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        int uiFlags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        getWindow().getDecorView().setSystemUiVisibility(uiFlags);
        setContentView(R.layout.activity_screen_clean);
        timer = findViewById(R.id.screenCleanTimer);
        running = true;
        tick.run();
    }

    @Override
    protected void onResume() {
        super.onResume();
        setOverlaysHidden(true);
    }

    @Override
    protected void onPause() {
        setOverlaysHidden(false);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        // Во время чистки ничего не делаем: экран закроется сам по таймеру.
    }

    @Override
    protected void onDestroy() {
        running = false;
        setOverlaysHidden(false);
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void setOverlaysHidden(boolean hidden) {
        if (overlaysHidden == hidden) return;
        overlaysHidden = hidden;
        try {
            OverlayWidgetService.setScreenCleanHidden(hidden);
        } catch (Throwable ignored) {
        }
        try {
            ScreenshotButtonService.setScreenCleanHidden(hidden);
        } catch (Throwable ignored) {
        }
        try {
            TaskManagerButtonService.setScreenCleanHidden(hidden);
        } catch (Throwable ignored) {
        }
    }
}
