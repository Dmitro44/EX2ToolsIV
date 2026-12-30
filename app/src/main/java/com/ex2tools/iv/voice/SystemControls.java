package com.ex2tools.iv.voice;

import android.content.Context;
import android.media.AudioManager;
import android.provider.Settings;

import com.ex2tools.iv.body.BodyController;
import com.ex2tools.iv.car.CarConnection;
import com.ex2tools.iv.car.CarProps;

public final class SystemControls {

    private SystemControls() {
    }

    public static int volumePercent(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return 0;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int current = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        return max <= 0 ? 0 : Math.round(current * 100f / max);
    }

    public static void setVolumePercent(Context c, int percent) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int value = Math.round(Math.max(0, Math.min(100, percent)) * max / 100f);
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0);
        } catch (Throwable ignored) {
        }
    }

    public static void stepVolume(Context c, int deltaPercent) {
        setVolumePercent(c, volumePercent(c) + deltaPercent);
    }

    public static void mute(Context c, boolean value) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            int current = volumePercent(c);
            android.content.SharedPreferences prefs = c.getSharedPreferences(
                    "ex2_system_controls", Context.MODE_PRIVATE);
            if (value) {
                if (current > 0) {
                    prefs.edit().putInt("mute_restore_pct", current).apply();
                }
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_MUTE, 0);
            } else {
                int saved = prefs.getInt("mute_restore_pct", 30);
                if (saved <= 0) saved = 30;
                setVolumePercent(c, saved);
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_UNMUTE, 0);
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean isMuted(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        try {
            // Steering-wheel volume buttons can raise the stream volume without
            // clearing the vendor's muted flag. A non-zero stream volume means
            // sound is actually on, so rely on the volume first.
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) > 0) return false;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean bluetoothEnabled(Context c) {
        try {
            android.bluetooth.BluetoothAdapter adapter =
                    android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            return adapter != null && adapter.getState() == android.bluetooth.BluetoothAdapter.STATE_ON;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean setBluetoothEnabled(Context c, boolean enabled) {
        try {
            android.bluetooth.BluetoothAdapter adapter =
                    android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) return false;
            int state = adapter.getState();
            if (enabled) {
                if (state == android.bluetooth.BluetoothAdapter.STATE_ON
                        || state == android.bluetooth.BluetoothAdapter.STATE_TURNING_ON) return true;
                return adapter.enable();
            }
            if (state == android.bluetooth.BluetoothAdapter.STATE_OFF
                    || state == android.bluetooth.BluetoothAdapter.STATE_TURNING_OFF) return true;
            return adapter.disable();
        } catch (Throwable t) {
            return false;
        }
    }

    public static int brightnessPercent(Context c) {
        return Math.round(brightnessValue(c) * 100f / 255f);
    }

    private static int brightnessValue(Context c) {
        return Math.max(0, readBrightnessValue(c));
    }

    /** Returns the current system brightness (0–255), or -1 if unavailable. */
    public static int readBrightnessValue(Context c) {
        try {
            int value = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
            return Math.max(0, Math.min(255, value));
        } catch (Throwable t) {
            return -1;
        }
    }

    public static int percentToBrightnessValue(int percent) {
        return Math.round(Math.max(0, Math.min(100, percent)) * 255f / 100f);
    }

    public static boolean wouldIncreaseBrightness(Context c, int percent) {
        return percentToBrightnessValue(percent) > brightnessValue(c);
    }

    public static boolean setBrightnessPercent(Context c, int percent) {
        try {
            return Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS,
                    percentToBrightnessValue(percent));
        } catch (Throwable t) {
            return false;
        }
    }

    public static void stepBrightness(Context c, int deltaPercent) {
        setBrightnessPercent(c, brightnessPercent(c) + deltaPercent);
    }

    public static boolean setDayNight(Context c, boolean night) {
        com.ex2tools.iv.vehicle.CommandDispatcher.Result result =
                BodyController.get().setDayNight(night);
        if (result != null && result.ok()) return true;
        try {
            return Settings.System.putString(c.getContentResolver(), "day_night",
                    night ? "night" : "day");
        } catch (Throwable t) {
            return false;
        }
    }
}
