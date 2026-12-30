package com.ex2tools.iv.status;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Passes the user-ordered status icon list to the patched SystemUI plugin.
 *
 * <p>The value is persisted in Settings.System so the plugin can pick it up
 * after a SystemUI restart, and broadcast to the running SystemUI process for
 * an immediate re-layout. The plugin maps each flag_status_icon_describe to a
 * stable rank slot on read via StatusIconInfo.getRank().</p>
 */
public final class StatusOrderSetting {
    public static final String ACTION = "com.ex2tools.iv.action.ORDER_CONFIG";
    public static final String SETTING = "ex2_status_order";
    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";

    private static final String[] KEYS = {
            "temp", "trip", "aux12v", "brightness", "wifi", "battery", "total", "overlay", "cpu",
            "split"
    };
    private static final String[] DESCRIBES = {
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

    private StatusOrderSetting() {
    }

    public static void sync(Context context) {
        apply(context, Prefs.statusOrder(context));
    }

    public static void apply(Context context, List<String> order) {
        String value = encode(order);
        try {
            Settings.System.putString(context.getContentResolver(), SETTING, value);
        } catch (Throwable t) {
            LogStore.add(context, "status order setting: " + t);
        }
        try {
            Intent intent = new Intent(ACTION)
                    .setPackage(SYSTEMUI_PACKAGE)
                    .putExtra("order", value);
            context.sendBroadcast(intent);
        } catch (Throwable t) {
            LogStore.add(context, "status order broadcast: " + t);
        }
    }

    public static String encode(List<String> order) {
        Set<String> out = new LinkedHashSet<>();
        if (order != null) {
            for (String key : order) {
                String describe = describeFor(key);
                if (describe != null) out.add(describe);
            }
        }
        for (String describe : DESCRIBES) out.add(describe);
        StringBuilder sb = new StringBuilder();
        for (String describe : out) {
            if (sb.length() > 0) sb.append(',');
            sb.append(describe);
        }
        return sb.toString();
    }

    private static String describeFor(String key) {
        if (key == null) return null;
        for (int i = 0; i < KEYS.length; i++) {
            if (KEYS[i].equals(key)) return DESCRIBES[i];
        }
        return null;
    }
}
