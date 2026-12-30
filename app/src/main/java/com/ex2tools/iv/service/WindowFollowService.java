package com.ex2tools.iv.service;

import android.app.NotificationManager;
import android.app.Service;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.vehicle.VhalGateway;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * «Окна следуют за дверью» — расширенная версия по образцу Star Automation
 * WindowCrack и Tafi Auto:
 *
 * <p>При открытии двери на стоянке (скорость &le; 1 км/ч) опускает стекло
 * этой двери до выбранного процента (по умолчанию 10%), но только если оно
 * сейчас почти закрыто (0–5%). При закрытии двери возвращает прежнее
 * положение. Опции: процент, противоположная сторона, только передние двери.
 * Если стекло не сдвинулось после записи — повторная попытка через
 * Geely-vendor свойство (591405227).</p>
 *
 * <p>Свойства: двери 0x16400B00 / vendor 641736873, стёкла 0x13400BC0 /
 * vendor 591405227, скорость 291504647. Дверь: 1 — открыта, 0/2 — закрыта,
 * остальные значения игнорируются. Зоны дверей 1/4/16/64, стёкол
 * 16/64/256/1024.</p>
 */
public final class WindowFollowService extends Service {

    private static final int DOOR_POS_AOSP = CarProps.DOOR_POS;          // 373295872
    private static final int DOOR_POS_VENDOR = 641736873;
    private static final int DOOR_LOCK_VENDOR = 641736874;
    private static final int WINDOW_POS_AOSP = CarProps.WINDOW_POSITION; // 322964416
    private static final int WINDOW_POS_VENDOR = 591405227;
    private static final int SPEED = CarProps.PERF_VEHICLE_SPEED;        // 291504647

    private static final int[] DOOR_AREAS = {1, 4, 16, 64};
    private static final int[] WINDOW_AREAS = {16, 64, 256, 1024};

    private static final int OPEN_THRESHOLD = 5;
    private static final int TOLERANCE = 4;
    private static final float STOPPED_KMH = 1.0f;
    private static final float MOVING_KMH = 3.0f;
    private static final long TICK_MS = 500L;
    private static final long VERIFY_MS = 2000L;
    private static final int WRITE_TRIES = 2;

    private static final String ACTION_STOP =
            "com.ex2tools.iv.action.WINDOW_FOLLOW_STOP";

    private volatile boolean running;
    private HandlerThread thread;
    private volatile Handler worker;
    private volatile CarPropertyManager cpm;
    private volatile int doorProp = DOOR_POS_AOSP;
    private volatile int windowProp = WINDOW_POS_AOSP;

    /** Состояние дверей: true — открыта. Обновляется только в worker-потоке. */
    private final Map<Integer, Boolean> doors = new HashMap<>();
    /** Открытые нами стёкла: зона стекла → позиция до открытия. */
    private final Map<Integer, Integer> saved = new HashMap<>();
    /** Целевая позиция открытия для каждого стекла. */
    private final Map<Integer, Integer> targets = new HashMap<>();
    /** Какая дверь открыла какое стекло (с учётом «противоположной стороны»). */
    private final Map<Integer, Integer> openedByDoor = new HashMap<>();
    private Integer lastLock;

    public static void startIfEnabled(Context c) {
        if (!Prefs.windowFollowDoor(c)) return;
        try {
            ContextCompat.startForegroundService(c, new Intent(c, WindowFollowService.class));
            LogStore.add(c, "window follow: start requested");
        } catch (Throwable t) {
            LogStore.add(c, "window follow start failed: " + t);
        }
    }

    /** Останавливает сервис с восстановлением стёкол (команда обрабатывается в worker). */
    public static void stop(Context c) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, WindowFollowService.class).setAction(ACTION_STOP));
        } catch (Throwable t) {
            try {
                c.stopService(new Intent(c, WindowFollowService.class));
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NotificationHelper.ID_WINDOW,
                NotificationHelper.windowFollow(this));
        running = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            Handler h = worker;
            if (h != null) {
                h.post(() -> {
                    restoreAll("switch off");
                    stopSelf();
                });
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (thread == null) {
            if (!Prefs.windowFollowDoor(this)) {
                stopSelf();
                return START_NOT_STICKY;
            }
            thread = new HandlerThread("ex2-window-follow");
            thread.start();
            worker = new Handler(thread.getLooper());
            worker.post(this::connect);
        }
        return START_STICKY;
    }

    private void connect() {
        if (!running) return;
        if (!Prefs.windowFollowDoor(this)) {
            stopSelf();
            return;
        }
        try {
            if (!VhalGateway.get().ensure(this)) {
                worker.postDelayed(this::connect, 2000L);
                return;
            }
        } catch (Throwable t) {
            LogStore.add(this, "window follow: VHAL connect failed: " + t);
            worker.postDelayed(this::connect, 2000L);
            return;
        }
        CarPropertyManager manager = VhalGateway.get().cpm();
        if (manager == null) {
            worker.postDelayed(this::connect, 2000L);
            return;
        }
        cpm = manager;

        doorProp = (readInt(DOOR_POS_AOSP, 1) == null
                && readInt(DOOR_POS_VENDOR, 1) != null)
                ? DOOR_POS_VENDOR : DOOR_POS_AOSP;
        windowProp = (readInt(WINDOW_POS_AOSP, 16) == null
                && readInt(WINDOW_POS_VENDOR, 16) != null)
                ? WINDOW_POS_VENDOR : WINDOW_POS_AOSP;

        try {
            manager.registerCallback(callback, doorProp, 0f);
        } catch (Throwable t) {
            LogStore.add(this, "window follow: door callback failed: " + t);
        }
        try {
            manager.registerCallback(callback, DOOR_LOCK_VENDOR, 0f);
        } catch (Throwable ignored) {
            // Блокировка дверей есть не на всех прошивках — не критично.
        }

        doors.clear();
        for (int area : DOOR_AREAS) {
            Boolean open = decodeDoor(readInt(doorProp, area));
            if (open != null) doors.put(area, open);
        }
        LogStore.add(this, "window follow: ready doorProp=0x"
                + Integer.toHexString(doorProp) + " windowProp=0x"
                + Integer.toHexString(windowProp) + " doors=" + doors
                + " percent=" + Prefs.windowFollowPercent(this)
                + " opposite=" + Prefs.windowFollowOpposite(this)
                + " frontOnly=" + Prefs.windowFollowFrontOnly(this));
        worker.postDelayed(this::tick, TICK_MS);
    }

    private final CarPropertyManager.CarPropertyEventCallback callback =
            new CarPropertyManager.CarPropertyEventCallback() {
                @Override
                public void onChangeEvent(CarPropertyValue value) {
                    if (value == null) return;
                    final int id = value.getPropertyId();
                    final int area = value.getAreaId();
                    final Object raw = value.getValue();
                    Handler h = worker;
                    if (h == null) return;
                    h.post(() -> {
                        if (!running) return;
                        if (id == doorProp) {
                            handleDoor(area, raw);
                        } else if (id == DOOR_LOCK_VENDOR) {
                            handleLock(area, raw);
                        }
                    });
                }

                @Override
                public void onErrorEvent(int propertyId, int zone) {
                }
            };

    private void tick() {
        if (!running) return;
        if (!Prefs.windowFollowDoor(this)) {
            restoreAll("switch off");
            stopSelf();
            return;
        }
        for (int area : DOOR_AREAS) {
            Integer value = readInt(doorProp, area);
            if (value != null) handleDoor(area, value);
        }
        if (!saved.isEmpty()) {
            Float speed = readSpeed();
            if (speed != null && speed >= MOVING_KMH) {
                restoreAll("car moving " + speed + " km/h");
            }
        }
        worker.postDelayed(this::tick, TICK_MS);
    }

    private void handleDoor(int area, Object raw) {
        Integer value = toInt(raw);
        if (value == null) return;
        Boolean open = decodeDoor(value);
        if (open == null) return;
        Boolean previous = doors.put(area, open);
        if (previous == null || previous.equals(open)) return;
        LogStore.add(this, "window follow: door area " + area + " "
                + (open ? "opened" : "closed") + " raw=" + value);
        if (open) onOpened(area);
        else onClosed(area);
    }

    private void onOpened(int doorArea) {
        if (!Prefs.windowFollowDoor(this)) return;
        if (Prefs.windowFollowFrontOnly(this) && doorArea != 1 && doorArea != 4) {
            return;
        }
        if (!stationary()) {
            Float speed = readSpeed();
            LogStore.add(this, "window follow: not stationary"
                    + (speed == null ? "" : " (" + speed + " km/h)")
                    + ", not opening");
            return;
        }
        int targetPercent = Prefs.windowFollowPercent(this);
        int windowArea = targetWindowArea(doorArea, Prefs.windowFollowOpposite(this));
        if (windowArea == 0) return;
        if (saved.containsKey(windowArea)) return;
        Integer current = readInt(windowProp, windowArea);
        if (current == null) {
            LogStore.add(this, "window follow: window " + windowArea
                    + " unreadable, not opening");
            return;
        }
        if (current < 0 || current > OPEN_THRESHOLD || current >= targetPercent) {
            LogStore.add(this, "window follow: door " + doorArea + " opened, window "
                    + windowArea + " at " + current + "%, target " + targetPercent
                    + "%, skip");
            return;
        }
        saved.put(windowArea, current);
        targets.put(windowArea, targetPercent);
        openedByDoor.put(doorArea, windowArea);
        int read = writeWindowVerified(windowArea, targetPercent);
        if (read >= 0) {
            LogStore.add(this, "window follow: door " + doorArea
                    + " opened, window " + windowArea + " " + current
                    + "% -> " + read + "% (target " + targetPercent + "%)");
        } else {
            saved.remove(windowArea);
            targets.remove(windowArea);
            openedByDoor.remove(doorArea);
            LogStore.add(this, "window follow: door " + doorArea
                    + " opened, window " + windowArea + " write failed");
        }
    }

    private void onClosed(int doorArea) {
        Integer windowArea = openedByDoor.get(doorArea);
        if (windowArea == null) return;
        restoreWindow(windowArea, doorArea, "door " + doorArea + " closed");
    }

    private void handleLock(int area, Object raw) {
        Integer value = toInt(raw);
        if (value == null || area != 1) return;
        Integer previous = lastLock;
        lastLock = value;
        if (previous != null && previous == 0 && value != 0 && !saved.isEmpty()) {
            restoreAll("car locked");
        }
    }

    private boolean stationary() {
        Float speed = readSpeed();
        if (speed != null) return speed <= STOPPED_KMH;
        try {
            return Telemetry.gear(this) == CarProps.GEAR_PARK;
        } catch (Throwable t) {
            return false;
        }
    }

    private void restoreWindow(int windowArea, int doorArea, String reason) {
        Integer previous = saved.remove(windowArea);
        Integer target = targets.remove(windowArea);
        if (doorArea >= 0) {
            openedByDoor.remove(doorArea);
        } else {
            List<Integer> keys = new ArrayList<>();
            for (Map.Entry<Integer, Integer> e : openedByDoor.entrySet()) {
                if (e.getValue() != null && e.getValue() == windowArea) keys.add(e.getKey());
            }
            for (Integer key : keys) openedByDoor.remove(key);
        }
        if (previous == null) return;
        Integer current = readInt(windowProp, windowArea);
        if (current == null) {
            LogStore.add(this, "window follow: window " + windowArea
                    + " unreadable while restoring (" + reason + ")");
            return;
        }
        if (target != null && Math.abs(current - target) > TOLERANCE) {
            LogStore.add(this, "window follow: window " + windowArea
                    + " moved manually to " + current + "%, leaving ("
                    + reason + ")");
            return;
        }
        int value = Math.max(0, Math.min(100, previous));
        if (Math.abs(current - value) <= TOLERANCE) return;
        int read = writeWindowVerified(windowArea, value);
        if (read >= 0) {
            LogStore.add(this, "window follow: window " + windowArea
                    + " restored " + current + "% -> " + read + "% ("
                    + reason + ")");
        } else {
            LogStore.add(this, "window follow: window " + windowArea
                    + " restore to " + value + "% failed (" + reason + ")");
        }
    }

    private void restoreAll(String reason) {
        if (saved.isEmpty()) return;
        for (Integer windowArea : new ArrayList<>(saved.keySet())) {
            restoreWindow(windowArea, -1, reason);
        }
    }

    private int writeWindowVerified(int windowArea, int value) {
        int target = Math.max(0, Math.min(100, value));
        for (int attempt = 1; attempt <= WRITE_TRIES; attempt++) {
            boolean wrote = setWindow(windowArea, target);
            if (!wrote) {
                LogStore.add(this, "window follow: set window " + windowArea
                        + "=" + target + " attempt " + attempt + " failed");
            }
            sleep(VERIFY_MS);
            Integer read = readInt(windowProp, windowArea);
            if (read != null && Math.abs(read - target) <= TOLERANCE) {
                return read;
            }
            if (attempt < WRITE_TRIES) {
                // Tafi's WindowMoveCheck: after 2.5 s the window did not move —
                // explicitly try the Geely vendor property and keep it if it works.
                int alt = windowProp == WINDOW_POS_AOSP ? WINDOW_POS_VENDOR : WINDOW_POS_AOSP;
                if (setWindowProperty(alt, windowArea, target)) {
                    windowProp = alt;
                    LogStore.add(this, "window follow: retry via 0x"
                            + Integer.toHexString(alt) + " for window " + windowArea);
                }
            }
            if (attempt == WRITE_TRIES) {
                LogStore.add(this, "window follow: verify failed window "
                        + windowArea + " target=" + target + " read=" + read);
            }
        }
        return -1;
    }

    private boolean setWindow(int area, int value) {
        if (setWindowProperty(windowProp, area, value)) return true;
        int fallback = windowProp == WINDOW_POS_AOSP
                ? WINDOW_POS_VENDOR : WINDOW_POS_AOSP;
        if (setWindowProperty(fallback, area, value)) {
            windowProp = fallback;
            LogStore.add(this, "window follow: switched window prop to 0x"
                    + Integer.toHexString(fallback));
            return true;
        }
        return false;
    }

    private boolean setWindowProperty(int prop, int area, int value) {
        CarPropertyManager manager = cpm;
        if (manager == null) return false;
        try {
            manager.setIntProperty(prop, area, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private Integer readInt(int id, int area) {
        CarPropertyManager manager = cpm;
        if (manager == null) return null;
        try {
            return manager.getIntProperty(id, area);
        } catch (Throwable t) {
            return null;
        }
    }

    private Float readSpeed() {
        CarPropertyManager manager = cpm;
        if (manager == null) return null;
        try {
            return manager.getFloatProperty(SPEED, 0);
        } catch (Throwable ignored) {
        }
        try {
            return (float) manager.getIntProperty(SPEED, 0);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Boolean decodeDoor(int value) {
        if (value == 1) return Boolean.TRUE;
        if (value == 0 || value == 2) return Boolean.FALSE;
        return null;
    }

    private static Integer toInt(Object raw) {
        if (raw instanceof Number) return ((Number) raw).intValue();
        if (raw instanceof Boolean) return ((Boolean) raw) ? 1 : 0;
        return null;
    }

    private static int targetWindowArea(int doorArea, boolean opposite) {
        if (!opposite) {
            if (doorArea == 1) return 16;
            if (doorArea == 4) return 64;
            if (doorArea == 16) return 256;
            if (doorArea == 64) return 1024;
            return 0;
        }
        if (doorArea == 1) return 64;
        if (doorArea == 4) return 16;
        if (doorArea == 16) return 1024;
        if (doorArea == 64) return 256;
        return 0;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        CarPropertyManager manager = cpm;
        if (manager != null) {
            try {
                manager.unregisterCallback(callback);
            } catch (Throwable ignored) {
            }
        }
        if (thread != null) {
            thread.quitSafely();
            thread = null;
        }
        worker = null;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NotificationHelper.ID_WINDOW);
        } catch (Throwable ignored) {
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
