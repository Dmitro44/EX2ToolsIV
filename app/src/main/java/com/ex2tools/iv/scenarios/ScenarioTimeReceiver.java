package com.ex2tools.iv.scenarios;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;

/** AlarmManager receiver for time-trigger boundaries. */
public final class ScenarioTimeReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            ContextCompat.startForegroundService(context,
                    new Intent(context, ScenarioService.class)
                            .setAction(ScenarioService.ACTION_TIME_ALARM));
        } catch (Throwable t) {
            LogStore.add(context, "scenario time alarm start failed: " + t);
        }
    }
}
