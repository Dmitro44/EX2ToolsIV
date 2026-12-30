package com.ex2tools.date;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** HashMap with capacity 64; integer cell keys 0..63 iterate in ascending order. */
final class Cells extends HashMap<Object, Object> {
    Cells(Map<?, ?> source) {
        super(64);
        if (source != null) {
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                put(entry.getKey(), entry.getValue());
            }
        }
    }
}

/**
 * EX2ToolsIV custom status icon ordering, StarUI TopOrder style.
 *
 * <p>SystemUI's stock StatusIconManager rejects a rank change when the target
 * rank is currently occupied (swapping two icons always hits this). Instead of
 * fighting allowToInsert, this class hooks StatusIconInfo.getRank(): the
 * effective rank of our icons is remapped on every read from the order string
 * provided by the EX2ToolsIV app. StatusContentLayout instances register
 * themselves from addIcon(); when the order changes they are asked to run
 * onConfigurationChange(), which calls StatusIconPositionManager.updatePosition()
 * and re-lays the icons using the remapped ranks.</p>
 */
public final class Ex2Order {
    public static final String ACTION = "com.ex2tools.iv.action.ORDER_CONFIG";
    public static final String SETTING = "ex2_status_order";
    private static final String TAG = "Ex2Order";

    // Same free rank slots used by the app (built-in ids use ranks <= 26,
    // 24..26 are reserved for stock charging/authority/usb icons).
    private static final int[] POOL = {
            22, 23, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38
    };

    private static final String[] DEFAULTS = {
            "StatusIcon_OutsideTemperature",
            "StatusIcon_TripMileage",
            "StatusIcon_Aux12v",
            "StatusIcon_BrightnessApply",
            "StatusIcon_WifiApply",
            "StatusIcon_BatteryPercent",
            "StatusIcon_TotalMileage",
            "StatusIcon_OverlayToggle",
            "StatusIcon_CpuThermal",
            "StatusIcon_SplitScreen"
    };

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<WeakReference<Object>> LAYOUTS = new ArrayList<>();
    private static volatile Map<String, Integer> ranks = new LinkedHashMap<>();
    private static volatile String loadedRaw;
    private static Context appContext;
    private static boolean listening;
    private static boolean polling;
    private static Method getDescribe;

    private static final Runnable POLL = new Runnable() {
        @Override
        public void run() {
            try {
                refreshFromSettings(true);
            } catch (Throwable t) {
                Log.w(TAG, "poll failed", t);
            }
            MAIN.postDelayed(this, 1000L);
        }
    };

    private Ex2Order() {
    }

    /** Called from the patched StatusContentLayout.addIcon(). */
    public static void registerLayout(Object layout) {
        if (layout == null) return;
        try {
            if (layout instanceof View) init(((View) layout).getContext());
            synchronized (LAYOUTS) {
                for (int i = LAYOUTS.size() - 1; i >= 0; i--) {
                    Object existing = LAYOUTS.get(i).get();
                    if (existing == null) LAYOUTS.remove(i);
                    else if (existing == layout) return;
                }
                LAYOUTS.add(new WeakReference<>(layout));
            }
            orderedCells(layout);
        } catch (Throwable t) {
            Log.w(TAG, "register layout failed", t);
        }
    }

    /**
     * Stock StatusIconPositionManager packs icons into mPositionMap and relies
     * on its keySet() iteration order. A default-capacity HashMap scrambles
     * ranks >= 16 (e.g. 22,23,27...); use a 64-slot map so cell keys iterate
     * 0..63 in ascending order, like StarUI's TopOrder$Cells.
     */
    private static void orderedCells(Object layout) {
        try {
            Field managerField = layout.getClass().getDeclaredField("mPositionManager");
            managerField.setAccessible(true);
            Object manager = managerField.get(layout);
            if (manager == null) return;
            Field mapField = manager.getClass().getDeclaredField("mPositionMap");
            mapField.setAccessible(true);
            Object map = mapField.get(manager);
            if (map instanceof Cells || !(map instanceof Map)) return;
            mapField.set(manager, new Cells((Map<?, ?>) map));
            Log.i(TAG, "position map replaced with 64-slot Cells");
        } catch (Throwable t) {
            Log.w(TAG, "ordered cells failed", t);
        }
    }

    /** Called from the patched StatusIconInfo.getRank(). */
    public static int rank(Object info, int originalRank) {
        try {
            if (info == null) return originalRank;
            if (ranks.isEmpty()) initFromThread();
            Map<String, Integer> map = ranks;
            if (map.isEmpty()) return originalRank;
            String describe = describe(info);
            if (describe == null) return originalRank;
            Integer rank = map.get(describe);
            return rank == null ? originalRank : rank;
        } catch (Throwable t) {
            return originalRank;
        }
    }

    private static String describe(Object info) throws Exception {
        if (getDescribe == null) {
            Method method = info.getClass().getDeclaredMethod("getDescribe");
            method.setAccessible(true);
            getDescribe = method;
        }
        Object value = getDescribe.invoke(info);
        return value instanceof String ? (String) value : null;
    }

    private static void initFromThread() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method currentApplication = activityThread.getMethod("currentApplication");
            Object app = currentApplication.invoke(null);
            if (app instanceof Context) init((Context) app);
        } catch (Throwable t) {
            Log.w(TAG, "app context unavailable", t);
        }
    }

    private static synchronized void init(Context context) {
        if (context == null) return;
        if (appContext == null) {
            Context app = context.getApplicationContext();
            appContext = app == null ? context : app;
        }
        if (!listening && appContext != null) {
            try {
                appContext.registerReceiver(new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent intent) {
                        if (intent != null && intent.hasExtra("order")) {
                            String raw = intent.getStringExtra("order");
                            if (raw != null) setRaw(raw, true);
                        }
                        refreshFromSettings(true);
                    }
                }, new IntentFilter(ACTION),
                        "android.permission.INSTALL_PACKAGES", MAIN);
                listening = true;
            } catch (Throwable t) {
                Log.w(TAG, "listener failed", t);
            }
        }
        if (!polling) {
            polling = true;
            MAIN.postDelayed(POLL, 1000L);
        }
        if (loadedRaw == null) {
            // Load silently; applying layouts is only safe outside a layout pass.
            refreshFromSettings(false);
        }
    }

    private static synchronized void refreshFromSettings(boolean apply) {
        if (appContext == null) return;
        String raw = "";
        try {
            String value = Settings.System.getString(appContext.getContentResolver(), SETTING);
            if (value != null) raw = value;
        } catch (Throwable t) {
            Log.w(TAG, "read setting failed", t);
            return;
        }
        setRaw(raw, apply);
    }

    private static synchronized void setRaw(String raw, boolean apply) {
        if (raw == null) raw = "";
        if (raw.equals(loadedRaw)) return;
        loadedRaw = raw;
        rebuild(raw);
        if (apply) applyLayouts();
    }

    private static void rebuild(String raw) {
        Set<String> ordered = new LinkedHashSet<>();
        if (raw != null && !raw.isEmpty()) {
            for (String part : raw.split(",")) {
                String name = part.trim();
                if (!name.isEmpty() && isKnown(name)) ordered.add(name);
            }
        }
        for (String name : DEFAULTS) ordered.add(name);
        Map<String, Integer> map = new LinkedHashMap<>();
        int index = 0;
        for (String name : ordered) {
            if (index >= POOL.length) break;
            map.put(name, POOL[index++]);
        }
        ranks = map;
        Log.i(TAG, "status order applied: " + ordered);
    }

    private static boolean isKnown(String name) {
        for (String known : DEFAULTS) {
            if (known.equals(name)) return true;
        }
        return false;
    }

    private static void applyLayouts() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(Ex2Order::applyLayouts);
            return;
        }
        List<Object> live = new ArrayList<>();
        synchronized (LAYOUTS) {
            for (int i = LAYOUTS.size() - 1; i >= 0; i--) {
                Object value = LAYOUTS.get(i).get();
                if (value == null) LAYOUTS.remove(i);
                else live.add(value);
            }
        }
        for (Object layout : live) {
            try {
                Method method = layout.getClass().getDeclaredMethod("onConfigurationChange");
                method.setAccessible(true);
                method.invoke(layout);
            } catch (Throwable t) {
                Log.w(TAG, "layout refresh failed", t);
            }
        }
    }
}
