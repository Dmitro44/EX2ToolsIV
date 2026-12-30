package com.ex2tools.iv.ui;

import android.content.Context;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Список, порядок и видимость карточек экрана «Обзор». */
public final class OverviewCards {

    public static final String BATTERY = "battery";
    public static final String RANGE = "range";
    public static final String VOLT = "volt";
    public static final String TEMP = "temp";
    public static final String CLIMATE = "climate";
    public static final String CONSUMPTION = "consumption";
    public static final String ODOMETER = "odometer";
    public static final String CABIN = "cabin";
    public static final String DRIVE = "drive";
    public static final String LAST_TRIP = "last_trip";
    public static final String LAST_CHARGE = "last_charge";
    public static final String PLAYING = "playing";
    public static final String ACTIONS = "actions";

    public static final String[] DEFAULT_ORDER = {
            BATTERY, RANGE, VOLT, TEMP, CLIMATE, CONSUMPTION, ODOMETER,
            CABIN, DRIVE, LAST_TRIP, LAST_CHARGE, PLAYING, ACTIONS
    };

    private OverviewCards() {
    }

    public static boolean isKnown(String key) {
        if (key == null) return false;
        for (String k : DEFAULT_ORDER) {
            if (k.equals(key)) return true;
        }
        return false;
    }

    /** Полный порядок карточек: сохранённый + новые ключи в конце по умолчанию. */
    public static List<String> order(Context c) {
        List<String> out = new ArrayList<>();
        String raw = Prefs.overviewOrder(c);
        if (raw != null && !raw.isEmpty()) {
            for (String part : raw.split(",")) {
                String key = part.trim();
                if (isKnown(key) && !out.contains(key)) out.add(key);
            }
        }
        for (String key : DEFAULT_ORDER) {
            if (!out.contains(key)) out.add(key);
        }
        return out;
    }

    public static Set<String> hidden(Context c) {
        Set<String> out = new LinkedHashSet<>();
        for (String key : Prefs.overviewHidden(c)) {
            if (isKnown(key)) out.add(key);
        }
        return out;
    }

    public static boolean isVisible(Context c, String key) {
        return !Prefs.overviewHidden(c).contains(key);
    }

    public static void saveOrder(Context c, List<String> order) {
        StringBuilder sb = new StringBuilder();
        if (order != null) {
            for (String key : order) {
                if (!isKnown(key)) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(key);
            }
        }
        Prefs.setOverviewOrder(c, sb.toString());
    }

    public static void saveHidden(Context c, Set<String> hidden) {
        Prefs.setOverviewHidden(c, hidden);
    }

    public static void reset(Context c) {
        Prefs.setOverviewOrder(c, "");
        Prefs.setOverviewHidden(c, new LinkedHashSet<>());
    }

    public static int titleRes(String key) {
        if (BATTERY.equals(key)) return R.string.overview_battery;
        if (RANGE.equals(key)) return R.string.overview_range;
        if (VOLT.equals(key)) return R.string.overview_volt;
        if (TEMP.equals(key)) return R.string.overview_temp;
        if (CLIMATE.equals(key)) return R.string.overview_climate;
        if (CONSUMPTION.equals(key)) return R.string.overview_consumption;
        if (ODOMETER.equals(key)) return R.string.overview_odometer;
        if (CABIN.equals(key)) return R.string.overview_cabin;
        if (DRIVE.equals(key)) return R.string.overview_drive_regen;
        if (LAST_TRIP.equals(key)) return R.string.overview_last_trip;
        if (LAST_CHARGE.equals(key)) return R.string.overview_last_charge;
        if (PLAYING.equals(key)) return R.string.overview_now_playing;
        if (ACTIONS.equals(key)) return R.string.overview_actions;
        return 0;
    }

    public static int iconRes(String key) {
        if (RANGE.equals(key)) return R.drawable.ic_tile_range;
        if (VOLT.equals(key)) return R.drawable.ic_tile_battery;
        if (TEMP.equals(key)) return R.drawable.ic_tile_temp;
        if (CLIMATE.equals(key)) return R.drawable.ic_tile_climate;
        if (CONSUMPTION.equals(key)) return R.drawable.ic_tile_consumption;
        if (ODOMETER.equals(key)) return R.drawable.ic_tile_odometer;
        if (CABIN.equals(key)) return R.drawable.ic_widget_thermometer;
        if (DRIVE.equals(key)) return R.drawable.ic_drive;
        if (LAST_TRIP.equals(key)) return R.drawable.ic_road;
        if (LAST_CHARGE.equals(key)) return R.drawable.ic_bolt;
        if (PLAYING.equals(key)) return R.drawable.ic_widget_player;
        if (ACTIONS.equals(key)) return R.drawable.ic_split;
        return R.drawable.ic_tile_battery;
    }
}
