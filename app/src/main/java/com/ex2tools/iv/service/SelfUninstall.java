package com.ex2tools.iv.service;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.apps.SteeringPatch;
import com.ex2tools.iv.car.HvacDigitalPatch;
import com.ex2tools.iv.car.RvcBlackBackground;
import com.ex2tools.iv.car.Ttl65;
import com.ex2tools.iv.car.VideoDriver;
import com.ex2tools.iv.lock.AutoLockService;
import com.ex2tools.iv.plugin.SystemUiPluginInstaller;
import com.ex2tools.iv.scenarios.ScenarioService;
import com.ex2tools.iv.screenshot.ScreenshotButtonService;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.split.SplitScreenService;
import com.ex2tools.iv.starapps.StarAppsManager;
import com.ex2tools.iv.status.StatusIconService;
import com.ex2tools.iv.tasks.TaskManagerButtonService;
import com.ex2tools.iv.voice.VoiceService;
import com.ex2tools.iv.widgets.OverlayWidgetService;
import com.ex2tools.iv.widgets.StockLauncherCards;
import com.ex2tools.iv.widgets.WidgetUpdateService;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * «Удалить EX2ToolsIV»: returns every applied tweak to the stock state, then uninstalls the app.
 * Runs on a worker thread; callers show progress/errors from the callback.
 */
public final class SelfUninstall {

    public interface Progress {
        void step(String text);
    }

    private static final String FACTORY_LOCK_SOUND = "/vendor/etc/carlock/yuedongyinghe.wav";

    private SelfUninstall() {
    }

    /** @return null on success (app is being uninstalled), or error text. */
    public static String run(Context context, Progress progress) {
        Context c = context.getApplicationContext();
        List<String> failures = new ArrayList<>();
        LogStore.add(c, "self-uninstall: start");

        step(progress, "Останавливаем сервисы…");
        stopServices(c);

        step(progress, "Возвращаем скрытые приложения…");
        try {
            if (ServiceModeManager.isActive(c)) {
                int n = ServiceModeManager.restoreAll(c, true);
                LogStore.add(c, "self-uninstall: restored hidden apps " + n);
                sleep(600L);
            }
        } catch (Throwable t) {
            failures.add("скрытые приложения: " + t);
        }

        step(progress, "Возвращаем поддержку кнопок руля…");
        try {
            SteeringPatch.State state = SteeringPatch.readState(c);
            if (state.patched()) {
                if (!state.canRestore()) {
                    failures.add("кнопки руля: нет резервной копии штатного keyserver");
                } else {
                    SteeringPatch.change(c, false);
                    boolean restored = false;
                    long deadline = System.currentTimeMillis() + 60000L;
                    while (System.currentTimeMillis() < deadline) {
                        sleep(700L);
                        SteeringPatch.State now = SteeringPatch.readState(c);
                        if (!now.patched() && !now.busy()) {
                            restored = true;
                            break;
                        }
                    }
                    if (!restored) failures.add("кнопки руля: восстановление не завершилось");
                }
            }
        } catch (Throwable t) {
            failures.add("кнопки руля: " + t);
        }

        step(progress, "Возвращаем штатный SystemUI…");
        try {
            if (Prefs.hvacDigital(c)) {
                if (!HvacDigitalPatch.remove(c)) {
                    LogStore.add(c, "self-uninstall: hvac digital remove failed: "
                            + HvacDigitalPatch.lastMessage());
                }
            }
            HvacDigitalPatch.removeSystemUi(c);
            if (SystemUiPluginInstaller.hasRuntimePatch(c)) {
                if (!SystemUiPluginInstaller.restore(c)) {
                    failures.add("SystemUI: " + SystemUiPluginInstaller.lastMessage());
                }
            }
        } catch (Throwable t) {
            failures.add("SystemUI: " + t);
        }

        step(progress, "Возвращаем фон камеры заднего хода…");
        try {
            if (RvcBlackBackground.isApplied(c)) {
                if (!RvcBlackBackground.remove(c)) {
                    failures.add("камера заднего хода: " + RvcBlackBackground.lastMessage());
                }
            }
        } catch (Throwable t) {
            failures.add("камера заднего хода: " + t);
        }

        step(progress, "Возвращаем штатный видеодрайвер…");
        try {
            if (VideoDriver.isApplied(c)) {
                if (!VideoDriver.apply(c, false)) {
                    failures.add("видеодрайвер: " + VideoDriver.lastMessage());
                }
            }
        } catch (Throwable t) {
            failures.add("видеодрайвер: " + t);
        }

        step(progress, "Отключаем TTL 65…");
        try {
            if (Prefs.ttl65(c)) {
                if (!Ttl65.apply(c, false)) failures.add("TTL 65: не удалось отключить");
            }
        } catch (Throwable t) {
            failures.add("TTL 65: " + t);
        }

        step(progress, "Останавливаем фикс навигатора…");
        try {
            NavFixService.stop(c);
        } catch (Throwable t) {
            LogStore.add(c, "self-uninstall: navfix stop: " + t);
        }

        step(progress, "Возвращаем карточки Flyme Auto…");
        try {
            if (Prefs.stockLauncherCardsHidden(c)) {
                StockLauncherCards.setHidden(c, false);
                sleep(600L);
            }
        } catch (Throwable t) {
            failures.add("карточки Flyme Auto: " + t);
        }

        step(progress, "Возвращаем заводской звук закрытия…");
        try {
            resetLockSound(c);
        } catch (Throwable t) {
            failures.add("звук закрытия: " + t);
        }

        step(progress, "Очищаем служебные настройки…");
        try {
            resetServiceSettings(c);
        } catch (Throwable t) {
            LogStore.add(c, "self-uninstall: reset settings: " + t);
        }

        step(progress, "Удаляем Star Android Auto и ViperFX…");
        try {
            StarAppsManager.Result starAacp = StarAppsManager.uninstall(c, StarAppsManager.PKG_AACP);
            if (!starAacp.ok) {
                failures.add("Star Android Auto и Apple CarPlay: " + starAacp.message);
            }
            StarAppsManager.Result starViper = StarAppsManager.uninstall(c, StarAppsManager.PKG_VIPER);
            if (!starViper.ok) {
                failures.add("Star ViperFX Equalizer: " + starViper.message);
            }
        } catch (Throwable t) {
            failures.add("StarApps: " + t);
        }

        step(progress, "Убираем белый список приложений…");
        try {
            if (!com.ex2tools.iv.tasks.LauncherWhitelistOverlay.rollback(c)) {
                failures.add("белый список приложений: не удалось удалить оверлей");
            }
        } catch (Throwable t) {
            failures.add("белый список приложений: " + t);
        }

        if (!failures.isEmpty()) {
            String message = "Не удалось вернуть штатное состояние:\n• "
                    + String.join("\n• ", failures)
                    + "\n\nПриложение не удалено. Исправьте причину и повторите.";
            LogStore.add(c, "self-uninstall: failed: " + failures);
            return message;
        }

        step(progress, "Удаляем приложение…");
        String error = uninstallSelf(c);
        if (error != null) {
            LogStore.add(c, "self-uninstall: uninstall failed: " + error);
            return "Не удалось удалить приложение: " + error;
        }
        LogStore.add(c, "self-uninstall: completed");
        return null;
    }

    private static void step(Progress progress, String text) {
        if (progress != null) progress.step(text);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void stopServices(Context c) {
        try { VoiceService.stop(c); } catch (Throwable ignored) {}
        try { OverlayWidgetService.stop(c); } catch (Throwable ignored) {}
        try { WidgetUpdateService.stop(c); } catch (Throwable ignored) {}
        try { ScenarioService.stop(c); } catch (Throwable ignored) {}
        try { StatusIconService.stop(c); } catch (Throwable ignored) {}
        try { ScreenshotButtonService.stop(c); } catch (Throwable ignored) {}
        try { TaskManagerButtonService.stop(c); } catch (Throwable ignored) {}
        try {
            com.ex2tools.iv.split.SplitScreenController.collapse(c);
        } catch (Throwable ignored) {
        }
        try { SplitScreenService.stop(c); } catch (Throwable ignored) {}
        try { AutoLockService.stop(c); } catch (Throwable ignored) {}
        try { DriveRegenWatchService.stop(c); } catch (Throwable ignored) {}
        try { com.ex2tools.iv.service.ComfortRestoreService.stop(c); } catch (Throwable ignored) {}
        try { c.stopService(new Intent(c, com.ex2tools.iv.voice.SteeringKeysService.class)); } catch (Throwable ignored) {}
        try { c.stopService(new Intent(c, CabinClimateService.class)); } catch (Throwable ignored) {}
        try { c.stopService(new Intent(c, com.ex2tools.iv.engine.EngineSoundService.class)); } catch (Throwable ignored) {}
    }

    private static void resetLockSound(Context c) {
        android.content.ContentResolver r = c.getContentResolver();
        Settings.System.putString(r, "lock_car_audio_path", FACTORY_LOCK_SOUND);
        Settings.System.putInt(r, "lock_car_audio_enable", 1);
        Settings.System.putString(r, "lock_car_audio_enable_check", "0");
    }

    private static void resetServiceSettings(Context c) {
        android.content.ContentResolver r = c.getContentResolver();
        Settings.System.putInt(r, "ex2_status_dock_enabled", 0);
        Settings.System.putInt(r, "ex2_status_dock_slots", 0);
        Settings.System.putInt(r, "ex2_status_bar_alpha", 100);
        Settings.System.putString(r, "ex2_status_order", "");
        Settings.System.putInt(r, "ex2_status_date_enabled", 0);
        Settings.Global.putLong(r, "ex2_climate_expiry", 0L);
        Settings.Global.putLong(r, "ex2_climate_heartbeat", 0L);
        Settings.System.putInt(r, "LEAVE_CAR_NOT_POWER_OFF", 0);
        Settings.System.putString(r, "LEAVE_CAR_NOT_POWER_OFF_TIME_STR", "");
    }

    private static int mutableFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
        return flags;
    }

    private static String uninstallSelf(Context c) {
        try {
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            String pkg = c.getPackageName();
            String action = pkg + ".SELF_UNINSTALL_" + System.nanoTime();
            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicInteger status = new AtomicInteger(Integer.MIN_VALUE);
            final String[] message = {""};
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    status.set(intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                            Integer.MIN_VALUE));
                    message[0] = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    latch.countDown();
                }
            };
            ContextCompat.registerReceiver(c, receiver, new IntentFilter(action),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            try {
                PendingIntent pending = PendingIntent.getBroadcast(c, 0,
                        new Intent(action).setPackage(pkg), mutableFlags());
                pi.uninstall(pkg, pending.getIntentSender());
                boolean got = latch.await(20L, TimeUnit.SECONDS);
                if (!got) return "Удаление не подтверждено системой — попробуйте ещё раз";
                int st = status.get();
                if (st == PackageInstaller.STATUS_SUCCESS) return null;
                String msg = message[0] == null || message[0].isEmpty()
                        ? ("status " + st) : message[0];
                return msg;
            } finally {
                try {
                    c.unregisterReceiver(receiver);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            return String.valueOf(t);
        }
    }
}
