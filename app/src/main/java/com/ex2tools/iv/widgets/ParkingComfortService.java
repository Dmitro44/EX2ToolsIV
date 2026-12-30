package com.ex2tools.iv.widgets;

import android.app.Dialog;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.R;
import com.ex2tools.iv.ui.FlymePress;
import com.ex2tools.iv.vehicle.VhalGateway;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Flyme-style duration picker for the stock Parking Comfort mode. */
public final class ParkingComfortService extends Service {

    private static final int[] MINUTES = {30, 60, 120, 180, 240, 300, 360, 420, 480};
    private static final int[] HOURS = {0, 1, 2, 3, 4, 5, 6, 7, 8};
    private static final int[] LABELS = {
            R.string.parking_comfort_30m, R.string.parking_comfort_1h,
            R.string.parking_comfort_2h, R.string.parking_comfort_3h,
            R.string.parking_comfort_4h, R.string.parking_comfort_5h,
            R.string.parking_comfort_6h, R.string.parking_comfort_7h,
            R.string.parking_comfort_8h
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private Dialog dialog;

    public static void start(Context c) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, ParkingComfortService.class));
        } catch (Throwable t) {
            LogStore.add(c, "parking comfort dialog start failed: " + t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NotificationHelper.ID_PARKING_COMFORT,
                NotificationHelper.parkingComfort(this));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (dialog == null) showDialog();
        return START_NOT_STICKY;
    }

    private void showDialog() {
        try {
            dialog = new Dialog(this, R.style.Theme_EX2ToolsIV_Dialog);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setContentView(R.layout.activity_parking_comfort);
            dialog.setCanceledOnTouchOutside(true);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(0.5f);
                window.setGravity(Gravity.CENTER);
                window.setLayout(dp(440), WindowManager.LayoutParams.WRAP_CONTENT);
            }
            LinearLayout options = dialog.findViewById(R.id.parking_comfort_options);
            View cancel = dialog.findViewById(R.id.parking_comfort_cancel);
            FlymePress.bind(cancel);
            cancel.setOnClickListener(v -> dismissAndStop());
            boolean active = Boolean.TRUE.equals(WidgetsCommon.readParkingComfort());
            List<Option> list = new ArrayList<>();
            if (active) {
                list.add(new Option(getString(R.string.parking_comfort_off), 0, 0, false));
            }
            for (int i = 0; i < MINUTES.length; i++) {
                list.add(new Option(getString(LABELS[i]), MINUTES[i], i + 1, true));
            }
            LayoutInflater inflater = LayoutInflater.from(this);
            for (Option option : list) {
                TextView row = (TextView) inflater.inflate(R.layout.item_parking_option,
                        options, false);
                row.setText(option.label);
                FlymePress.bind(row);
                row.setOnClickListener(v -> apply(option));
                options.addView(row);
            }
            dialog.setOnDismissListener(d -> {
                if (dialog == d) {
                    dialog = null;
                    stopSelf();
                }
            });
            dialog.show();
        } catch (Throwable t) {
            LogStore.add(this, "parking comfort dialog failed: " + t);
            stopSelf();
        }
    }

    private void apply(Option option) {
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (Throwable ignored) {
            }
            dialog = null;
        }
        new Thread(() -> {
            try {
                VhalGateway.get().ensure(this);
                WidgetsCommon.setParkingComfort(this, option.minutes, option.enable);
                writeStockState(option);
            } catch (Throwable t) {
                LogStore.add(this, "parking comfort apply failed: " + t);
            }
            main.post(() -> {
                Toast.makeText(this, option.enable
                        ? getString(R.string.parking_comfort_done, option.label)
                        : getString(R.string.parking_comfort_disabled),
                        Toast.LENGTH_SHORT).show();
                OverlayWidgetService.requestUpdate(this);
                stopSelf();
            });
        }, "parking-comfort").start();
    }

    private void writeStockState(Option option) {
        try {
            Settings.System.putInt(getContentResolver(), "LEAVE_CAR_NOT_POWER_OFF",
                    option.which);
            if (!option.enable) {
                Settings.System.putString(getContentResolver(),
                        "LEAVE_CAR_NOT_POWER_OFF_TIME_STR", "");
                return;
            }
            Calendar calendar = Calendar.getInstance();
            if (option.which == 1) calendar.add(Calendar.MINUTE, 30);
            else calendar.add(Calendar.HOUR_OF_DAY, HOURS[Math.min(option.which, 8)]);
            String text = String.format(Locale.US, "%02d:%02d",
                    calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE));
            Settings.System.putString(getContentResolver(),
                    "LEAVE_CAR_NOT_POWER_OFF_TIME_STR", text);
        } catch (Throwable ignored) {
        }
    }

    private void dismissAndStop() {
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (Throwable ignored) {
            }
            dialog = null;
        }
        stopSelf();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (Throwable ignored) {
            }
            dialog = null;
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static final class Option {
        final String label;
        final int minutes;
        final int which;
        final boolean enable;

        Option(String label, int minutes, int which, boolean enable) {
            this.label = label;
            this.minutes = minutes;
            this.which = which;
            this.enable = enable;
        }
    }
}
