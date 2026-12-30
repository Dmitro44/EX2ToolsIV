package com.ex2tools.iv.status;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;

/** Передаёт настройки дока (слоты/прозрачность) в runtime-патченный SystemUI-плагин. */
public final class StatusDockSetting {
    public static final String ACTION = "com.ex2tools.iv.action.DOCK_CONFIG";
    public static final String KEY_ENABLED = "ex2_status_dock_enabled";
    public static final String KEY_SLOTS = "ex2_status_dock_slots";
    public static final String KEY_ALPHA = "ex2_status_bar_alpha";
    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";

    private StatusDockSetting() {
    }

    public static void sync(Context context) {
        try {
            boolean enabled = Prefs.statusDockEnabled(context);
            int slots = Prefs.statusDockSlots(context);
            int alpha = Prefs.statusBarAlpha(context);
            Settings.System.putInt(context.getContentResolver(), KEY_ENABLED, enabled ? 1 : 0);
            Settings.System.putInt(context.getContentResolver(), KEY_SLOTS, slots);
            Settings.System.putInt(context.getContentResolver(), KEY_ALPHA, alpha);
        } catch (Throwable t) {
            LogStore.add(context, "status dock setting: " + t);
        }
        try {
            Intent intent = new Intent(ACTION)
                    .setPackage(SYSTEMUI_PACKAGE)
                    .putExtra("enabled", Prefs.statusDockEnabled(context))
                    .putExtra("slots", Prefs.statusDockSlots(context))
                    .putExtra("alpha", Prefs.statusBarAlpha(context));
            context.sendBroadcast(intent);
        } catch (Throwable t) {
            LogStore.add(context, "status dock broadcast: " + t);
        }
    }
}
