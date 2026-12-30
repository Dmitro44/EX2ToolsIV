package com.ex2tools.iv.lock;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.RangeModel;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.media.MediaSessionWatcher;
import com.ex2tools.iv.widgets.WidgetsCommon;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Full-screen dark screen with clock and vehicle summary. */
public final class LockActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private static volatile boolean showing;
    private static boolean inForeground;

    public static boolean isInForeground() {
        return inForeground;
    }

    /** Открыт ли сейчас экран блокировки (чтобы автоблокировка не срабатывала повторно). */
    public static boolean isShowing() {
        return showing;
    }

    private long openedAt;
    private volatile boolean running;
    private boolean startedMediaWatcher;

    private TextView date;
    private TextView battery;
    private TextView range;
    private TextView temp;
    private View musicBox;
    private TextView musicTitle;
    private TextView musicArtist;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            handler.postDelayed(this, 1000L);
            updateDate();
            updateMusic();
            io.execute(() -> {
                int soc = Telemetry.soc(LockActivity.this);
                float estimatedKm = RangeModel.estimateKm(LockActivity.this);
                float km = Float.isFinite(estimatedKm) ? estimatedKm : Telemetry.rangeKm(LockActivity.this);
                float outside = Telemetry.outsideTemp(LockActivity.this);
                runOnUiThread(() -> apply(soc, km, outside));
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.screenBrightness = 0.02f;
        getWindow().setAttributes(params);
        applyWindowMode();
        showing = true;
        setContentView(R.layout.activity_lock);

        date = findViewById(R.id.lockDate);
        battery = findViewById(R.id.lockBattery);
        range = findViewById(R.id.lockRange);
        temp = findViewById(R.id.lockTemp);
        musicBox = findViewById(R.id.lockMusicBox);
        musicTitle = findViewById(R.id.lockMusicTitle);
        musicArtist = findViewById(R.id.lockMusicArtist);
        openedAt = SystemClock.elapsedRealtime();

        View root = findViewById(R.id.lockRoot);
        GestureDetector detector = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (SystemClock.elapsedRealtime() - openedAt > 500L) {
                            try {
                                startActivity(new Intent(Intent.ACTION_MAIN)
                                        .addCategory(Intent.CATEGORY_HOME)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                            } catch (Throwable ignored) {
                            }
                            finish();
                        }
                        return true;
                    }
                });
        root.setOnTouchListener((v, event) -> detector.onTouchEvent(event));

        TextView hint = findViewById(R.id.lockHint);
        hint.animate().alpha(0f).setStartDelay(3200L).setDuration(800L).start();
        updateDate();
        updateMusic();
    }

    /**
     * Верхняя (статус-бар) и нижняя (навигация/док) системные панели настраиваются
     * независимо. Скрытая нижняя панель всегда «липкая» (IMMERSIVE_STICKY), чтобы
     * одиночное касание по экрану блокировки не вытягивало её.
     */
    private void applyWindowMode() {
        boolean showStatus = Prefs.lockStatusBar(this);
        boolean showBottom = Prefs.lockBottomBar(this);
        if (showStatus) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        } else {
            getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }
        int uiFlags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        if (!showStatus) {
            uiFlags |= View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        }
        if (!showBottom) {
            uiFlags |= View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        }
        getWindow().getDecorView().setSystemUiVisibility(uiFlags);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyWindowMode();
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
        openedAt = SystemClock.elapsedRealtime();
        applyWindowMode();
        running = true;
        ensureMediaWatcher();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        inForeground = false;
        running = false;
        handler.removeCallbacks(tick);
        if (startedMediaWatcher) {
            startedMediaWatcher = false;
            try {
                // Если виджет «Плеер» не включён, наблюдатель был запущен только
                // ради строки трека на экране блокировки — останавливаем его.
                if (!Prefs.overlayEnabled(this, WidgetsCommon.SIZE_PLAYER)) {
                    MediaSessionWatcher.stop();
                }
            } catch (Throwable ignored) {
            }
        }
        super.onPause();
    }

    private void ensureMediaWatcher() {
        if (!Prefs.lockMusicTitle(this)) return;
        if (MediaSessionWatcher.isStarted()) return;
        try {
            MediaSessionWatcher.start(getApplicationContext(), null);
            startedMediaWatcher = true;
        } catch (Throwable ignored) {
        }
    }

    private void updateMusic() {
        if (musicBox == null) return;
        if (!Prefs.lockMusicTitle(this)) {
            musicBox.setVisibility(View.GONE);
            return;
        }
        MediaSessionWatcher.Snapshot media = MediaSessionWatcher.snapshot();
        String title = media != null && media.hasSession && media.playing
                ? media.title : "";
        if (title == null || title.trim().isEmpty()) {
            musicBox.setVisibility(View.GONE);
            return;
        }
        String artist = media.artist == null ? "" : media.artist.trim();
        musicTitle.setText(title.trim());
        if (artist.isEmpty()) {
            musicArtist.setVisibility(View.GONE);
        } else {
            musicArtist.setText(artist);
            musicArtist.setVisibility(View.VISIBLE);
        }
        musicBox.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onDestroy() {
        showing = false;
        running = false;
        handler.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    private void updateDate() {
        try {
            date.setText(new SimpleDateFormat(
                    getString(R.string.lock_date_format), new Locale("ru"))
                    .format(new Date()));
        } catch (Throwable ignored) {
        }
    }

    private void apply(int soc, float km, float outside) {
        battery.setText(soc < 0 ? "-" : soc + "%");
        range.setText(Float.isNaN(km) ? "-" : Math.round(km) + " км");
        temp.setText(Float.isNaN(outside)
                ? "-"
                : String.format(Locale.US, "%.1f °C", outside));
    }
}
