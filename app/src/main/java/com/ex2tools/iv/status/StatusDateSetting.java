package com.ex2tools.iv.status;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;

/**
 * Passes the top-bar date toggle to the patched SystemUI plugin.
 *
 * <p>The value is persisted in Settings.System (visible to SystemUI across
 * restarts) and broadcast to the running SystemUI process so the clock updates
 * immediately. The plugin reads both; no app process needs to stay alive.</p>
 */
public final class StatusDateSetting {
    public static final String ACTION = "com.ex2tools.iv.action.DATE_CONFIG";
    public static final String SETTING = "ex2_status_date_enabled";
    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";

    private StatusDateSetting() {
    }

    public static void sync(Context context) {
        apply(context, Prefs.statusDate(context));
    }

    public static void apply(Context context, boolean enabled) {
        try {
            Settings.System.putInt(context.getContentResolver(), SETTING, enabled ? 1 : 0);
        } catch (Throwable t) {
            LogStore.add(context, "status date setting: " + t);
        }
        try {
            Intent intent = new Intent(ACTION)
                    .setPackage(SYSTEMUI_PACKAGE)
                    .putExtra("enabled", enabled);
            context.sendBroadcast(intent);
        } catch (Throwable t) {
            LogStore.add(context, "status date broadcast: " + t);
        }
    }
}
