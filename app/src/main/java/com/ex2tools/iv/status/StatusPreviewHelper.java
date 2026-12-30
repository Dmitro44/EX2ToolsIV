package com.ex2tools.iv.status;

import android.content.Context;
import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.voice.SystemControls;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Builds the same 72x72 icons used by StatusIconService for live settings previews. */
public final class StatusPreviewHelper {

    private static final int WIFI_OFF = 0;
    private static final int WIFI_SEARCHING = 1;
    private static final int WIFI_LEVEL0 = 2;
    private static final int WIFI_LEVEL1 = 3;
    private static final int WIFI_LEVEL2 = 4;
    private static final int WIFI_LEVEL3 = 5;
    private static final int WIFI_LEVEL4 = 6;

    private StatusPreviewHelper() {
    }

    public static Icon icon(Context c, String key) {
        switch (key) {
            case "temp": {
                float value = Telemetry.outsideTemp(c);
                boolean valid = !Float.isNaN(value);
                String formatted = String.format(Locale.US, "%.1f", value);
                return StatusIconPainter.text(valid ? formatted : "?", valid ? "°C" : "");
            }
            case "battery": {
                int soc = Telemetry.soc(c);
                float raw = Prefs.statusBatteryTenths(c) ? Telemetry.socRaw(c) : Float.NaN;
                boolean tenths = !Float.isNaN(raw);
                boolean valid = tenths || soc >= 0;
                String main;
                if (!valid) main = "?";
                else if (tenths) main = String.format(Locale.US, "%.1f", raw);
                else main = String.valueOf(soc);
                return StatusIconPainter.text(main, valid ? "%" : "");
            }
            case "aux12v": {
                float value = Telemetry.aux12v(c);
                boolean valid = !Float.isNaN(value);
                String main = valid ? String.format(Locale.US, "%.1f", value) : "?";
                return StatusIconPainter.text(main, valid ? "В" : "");
            }
            case "total": {
                float odo = Telemetry.odometerKm(c);
                boolean valid = !Float.isNaN(odo);
                return StatusIconPainter.text(valid ? String.valueOf(Math.round(odo)) : "?", "");
            }
            case "trip": {
                float odo = Telemetry.odometerKm(c);
                boolean valid = !Float.isNaN(odo);
                float trip = 0f;
                if (valid) {
                    float start = Prefs.tripStartKm(c);
                    if (start > 0f) trip = Math.max(0f, odo - start);
                }
                return StatusIconPainter.text(valid
                        ? String.format(Locale.US, "%.1f", trip) : "?", "");
            }
            case "wifi":
                return StatusIconPainter.wifi(wifiLevel(c));
            case "brightness": {
                int next = Prefs.statusBrightnessNextPct(c);
                boolean brighter = SystemControls.wouldIncreaseBrightness(c, next);
                return StatusIconPainter.brightness(c, brighter);
            }
            case "cpu": {
                CpuTelemetry.Reading reading = CpuTelemetry.sample(c);
                String load = reading != null && reading.loadPercent != null
                        ? reading.loadPercent + "%" : "--%";
                String temp = reading != null && reading.temperatureCelsius != null
                        ? reading.temperatureCelsius + "°C" : "--°C";
                return StatusIconPainter.cpu(load, temp,
                        reading != null && reading.loadPercent != null && reading.loadPercent >= 85,
                        reading != null && reading.temperatureCelsius != null
                                && reading.temperatureCelsius >= 75);
            }
            case "overlay":
                return StatusIconPainter.overlay(Prefs.overlayPinnedHidden(c));
            case "split":
                return StatusIconPainter.split(false);
            case "usb":
                return StatusIconPainter.usb(Prefs.hideUsbIcon(c));
            default:
                return StatusIconPainter.text("?", "");
        }
    }

    public static String datePreview() {
        Locale locale = Locale.getDefault();
        String pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "ddMMMM");
        String text = new SimpleDateFormat(pattern, locale).format(new Date());
        if (text.isEmpty()) return text;
        int first = text.offsetByCodePoints(0, 1);
        text = text.substring(0, first).toUpperCase(locale) + text.substring(first);
        int space = text.indexOf(' ');
        if (space > 0 && space < text.length() - 1) {
            return text.substring(0, space) + "\n" + text.substring(space + 1);
        }
        return text;
    }

    private static int wifiLevel(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null || !wm.isWifiEnabled()) return WIFI_OFF;
            ConnectivityManager cm = (ConnectivityManager) c.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo info = cm == null ? null : cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
            if (info == null || !info.isConnected()) return WIFI_SEARCHING;
            WifiInfo wifiInfo = wm.getConnectionInfo();
            if (wifiInfo == null) return WIFI_LEVEL4;
            int rssi = wifiInfo.getRssi();
            if (rssi <= -100 || rssi >= 0) return WIFI_SEARCHING;
            int level = WifiManager.calculateSignalLevel(rssi, 5);
            if (level == 0) return WIFI_LEVEL0;
            if (level == 1) return WIFI_LEVEL1;
            if (level == 2) return WIFI_LEVEL2;
            if (level == 3) return WIFI_LEVEL3;
            return WIFI_LEVEL4;
        } catch (Throwable t) {
            return WIFI_OFF;
        }
    }
}
