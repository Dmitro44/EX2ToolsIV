package com.ex2tools.iv.webui;

import android.content.Context;
import android.content.Intent;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.body.BodyController;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.ChargeStatusProbe;
import com.ex2tools.iv.car.HvacDigitalPatch;
import com.ex2tools.iv.car.RvcBlackBackground;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.car.Ttl65;
import com.ex2tools.iv.car.VideoDriver;
import com.ex2tools.iv.climate.Thermostat;
import com.ex2tools.iv.lock.LockActivity;
import com.ex2tools.iv.media.MediaSessionWatcher;
import com.ex2tools.iv.screenshot.ScreenshotTaker;
import com.ex2tools.iv.service.AppSync;
import com.ex2tools.iv.service.CabinClimateService;
import com.ex2tools.iv.service.MicToastSuppressor;
import com.ex2tools.iv.service.NavFixService;
import com.ex2tools.iv.split.SplitScreenController;
import com.ex2tools.iv.split.SplitScreenService;
import com.ex2tools.iv.ui.ScreenCleanActivity;
import com.ex2tools.iv.voice.SystemControls;
import com.ex2tools.iv.widgets.ClockWidgetProvider;
import com.ex2tools.iv.widgets.OverlayWidgetService;
import com.ex2tools.iv.widgets.WidgetCatalog;
import com.ex2tools.iv.widgets.WidgetUpdateService;
import com.ex2tools.iv.widgets.WidgetsCommon;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Состояние и действия для локального PWA EX2ToolsIV. */
public final class WebApi {

    private static final Object CACHE_LOCK = new Object();
    private static String cachedJson;
    private static long cachedAt;
    private static final long CACHE_MS = 500L;

    private static final ExecutorService BG = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ex2-webui-bg");
        t.setDaemon(true);
        return t;
    });

    private static final String[] OVERLAY_KEYS = {
            WidgetsCommon.SIZE_SPEED, WidgetsCommon.SIZE_APPS, WidgetsCommon.SIZE_CLOCK,
            WidgetsCommon.SIZE_OUTSIDE_TEMP, WidgetsCommon.SIZE_DRIVE_REGEN,
            WidgetsCommon.SIZE_DRIVE_MODE, WidgetsCommon.SIZE_REGEN, WidgetsCommon.SIZE_FAN,
            WidgetsCommon.SIZE_TEMP, WidgetsCommon.SIZE_VENT, WidgetsCommon.SIZE_RECIRC,
            WidgetsCommon.SIZE_HEATING, WidgetsCommon.SIZE_WINDSHIELD_HEAT,
            WidgetsCommon.SIZE_WHEEL_HEAT, WidgetsCommon.SIZE_SEAT_PASSENGER,
            WidgetsCommon.SIZE_PARKING_COMFORT, WidgetsCommon.SIZE_BATTERY_RANGE,
            WidgetsCommon.SIZE_REAL_RANGE, WidgetsCommon.SIZE_CPU, WidgetsCommon.SIZE_VOLUME,
            WidgetsCommon.SIZE_MUTE, WidgetsCommon.SIZE_PLAYER, WidgetsCommon.SIZE_SCENARIOS,
            WidgetsCommon.SIZE_PROFILES, WidgetsCommon.SIZE_WIPERS, WidgetsCommon.SIZE_POWER_OFF,
            WidgetsCommon.SIZE_LOCK, WidgetsCommon.SIZE_CLIMATE
    };

    private static final String[] STATUS_KEYS = {
            "temp", "trip", "aux12v", "cpu", "brightness", "wifi", "battery", "total", "overlay", "split"
    };

    private static final String[] STATUS_PREF_KEYS = {
            "status_temp_ext_enabled", "status_trip_km_enabled", "status_aux12v_enabled",
            "status_cpu_enabled", "status_brightness_enabled", "status_wifi_enabled",
            "status_battery_enabled", "status_total_km_enabled",
            "status_overlay_toggle_enabled", "status_split_enabled"
    };

    private WebApi() {
    }

    private static void invalidate() {
        synchronized (CACHE_LOCK) {
            cachedJson = null;
        }
    }

    // ------------------------------------------------------------------ state

    public static JSONObject state(Context context) {
        Context c = context.getApplicationContext();
        long now = System.currentTimeMillis();
        synchronized (CACHE_LOCK) {
            if (cachedJson != null && now - cachedAt < CACHE_MS) {
                try {
                    return new JSONObject(cachedJson);
                } catch (Throwable ignored) {
                }
            }
        }
        JSONObject root = new JSONObject();
        try {
            StatePart fCar = () -> carState(c);
            StatePart fClimate = () -> climateState(c);
            StatePart fWidgets = () -> widgetsState(c);
            StatePart fCarSettings = () -> carSettingsState(c);
            StatePart fSystem = () -> systemState(c);
            StatePart fJourney = () -> journeyState(c);
            root.put("ok", true);
            root.put("time", now);
            root.put("server", serverInfo(c));
            root.put("car", safe(fCar));
            root.put("climate", safe(fClimate));
            root.put("widgets", safe(fWidgets));
            root.put("carSettings", safe(fCarSettings));
            root.put("system", safe(fSystem));
            root.put("journey", safe(fJourney));
        } catch (Throwable t) {
            try {
                root.put("ok", false);
                root.put("error", String.valueOf(t));
            } catch (Throwable ignored) {
            }
        }
        synchronized (CACHE_LOCK) {
            cachedJson = root.toString();
            cachedAt = now;
        }
        return root;
    }

    private interface StatePart {
        JSONObject get() throws Exception;
    }

    private static JSONObject safe(StatePart part) {
        JSONObject o;
        try {
            o = part.get();
        } catch (Throwable t) {
            o = new JSONObject();
            try {
                o.put("error", String.valueOf(t));
            } catch (Throwable ignored) {
            }
        }
        return o;
    }

    private static JSONObject serverInfo(Context c) throws Exception {
        JSONObject o = new JSONObject();
        String version = "";
        try {
            version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        String ip = WebUiService.localIpv4();
        int port = WebUiService.runningPort() > 0 ? WebUiService.runningPort() : Prefs.webUiPort(c);
        o.put("version", version);
        o.put("port", port);
        o.put("ip", ip == null ? "" : ip);
        o.put("url", ip == null ? "" : "http://" + ip + ":" + port + "/");
        o.put("running", WebUiService.isRunning());
        o.put("android", android.os.Build.VERSION.RELEASE);
        return o;
    }

    private static JSONObject carState(Context c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ready", Telemetry.carReady(c));
        o.put("soc", Telemetry.soc(c));
        putFinite(o, "socRaw", Telemetry.socRaw(c));
        putFinite(o, "range", Telemetry.rangeKm(c));
        putFinite(o, "batteryKwh", Telemetry.batteryKwh(c));
        putFinite(o, "aux12v", Telemetry.aux12v(c));
        putFinite(o, "outside", Telemetry.outsideTemp(c));
        putFinite(o, "cabin", Telemetry.cabinTemp(c));
        putFinite(o, "inside", Telemetry.insideTemp(c));
        putFinite(o, "hvacTarget", Telemetry.hvacTarget(c));
        putFinite(o, "odometer", Telemetry.odometerKm(c));
        putFinite(o, "avg", Telemetry.avgConsumption(c));
        putFinite(o, "speed", WidgetsCommon.readSpeed(c));
        putFinite(o, "tripKm", WidgetsCommon.readTripKm(c));
        int gear = Telemetry.gear(c);
        o.put("gear", gear);
        o.put("gearLabel", gearLabel(gear));
        o.put("ignition", Telemetry.ignitionOn());
        int drive = Telemetry.driveNow(c);
        int regen = Telemetry.regenNow(c);
        o.put("drive", driveIndex(drive));
        o.put("regen", regenIndex(regen));
        o.put("driveLabel", safeLabel(() -> CarProps.driveLabel(c, drive)));
        o.put("regenLabel", safeLabel(() -> CarProps.regenLabel(c, regen)));
        o.put("charging", ChargeStatusProbe.isCharging(c));
        o.put("wifi", Telemetry.wifiEnabled(c));
        o.put("wifiLevel", Telemetry.wifiLevel(c));
        try {
            ChargeProbeSample sample = chargeSample(c);
            o.put("chargePowerKw", sample.powerKw);
            o.put("chargeActive", sample.charging);
            o.put("chargeSoc", sample.soc);
            o.put("chargeSoe", sample.soe);
        } catch (Throwable ignored) {
        }
        try {
            MediaSessionWatcher.Snapshot snap = MediaSessionWatcher.snapshot();
            JSONObject m = new JSONObject();
            m.put("has", snap.hasSession);
            m.put("title", snap.title);
            m.put("artist", snap.artist);
            m.put("playing", snap.playing);
            o.put("media", m);
        } catch (Throwable ignored) {
        }
        return o;
    }

    private static final class ChargeProbeSample {
        double powerKw;
        boolean charging;
        double soc;
        double soe;
    }

    private static ChargeProbeSample chargeSample(Context c) {
        ChargeProbeSample out = new ChargeProbeSample();
        try {
            com.ex2tools.iv.journey.ChargeProbe.Sample s =
                    com.ex2tools.iv.journey.ChargeProbe.sample(c);
            out.powerKw = Double.isFinite(s.powerKw) ? round(s.powerKw, 2) : 0;
            out.charging = s.activelyCharging;
            out.soc = Double.isFinite(s.socPercent) ? round(s.socPercent, 1) : -1;
            out.soe = Double.isFinite(s.soeKwh) ? round(s.soeKwh, 2) : -1;
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static JSONObject climateState(Context c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("enabled", Prefs.climateEnabled(c));
        o.put("target", round(Prefs.climateTarget(c), 1));
        o.put("mode", Prefs.climateMode(c));
        o.put("tolerance", Prefs.climateTolerance(c));
        o.put("boostDelta", Prefs.climateBoostDelta(c));
        o.put("dialOff", Prefs.climateDialOff(c));
        o.put("dialMax", Prefs.climateDialMax(c));
        o.put("holdAction", Prefs.climateHoldAction(c));
        o.put("holdLevel", Prefs.climateHoldLevel(c));
        o.put("flexVent", Prefs.climateFlexVent(c));
        o.put("flexVentHold", Prefs.climateFlexVentHold(c));
        o.put("flexFan", Prefs.climateFlexFan(c));
        o.put("boostFan", Prefs.climateBoostFan(c));
        o.put("noCooling", Prefs.climateNoCooling(c));
        o.put("acMode", Prefs.climateAcMode(c));
        o.put("recircMode", Prefs.climateRecircMode(c));
        o.put("humidityAc", Prefs.climateHumidityAc(c));
        o.put("humidityRecirc", Prefs.climateHumidityRecirc(c));
        o.put("freshMin", Prefs.climateFreshMin(c));
        putFinite(o, "trim", Prefs.climateTrim(c));
        o.put("status", Thermostat.status(c));
        o.put("level", Thermostat.lastLevel());
        o.put("dial", Thermostat.lastDial());
        o.put("active", Thermostat.isActive());

        JSONObject sensor = new JSONObject();
        putFinite(sensor, "temp", Prefs.sensorTemp(c));
        sensor.put("hum", Prefs.sensorHumidity(c));
        sensor.put("batt", Prefs.sensorBattery(c));
        long at = Prefs.sensorAt(c);
        sensor.put("ageSec", at > 0 ? (System.currentTimeMillis() - at) / 1000L : -1);
        sensor.put("mac", Prefs.sensorMac(c));
        o.put("sensor", sensor);

        JSONObject live = new JSONObject();
        putNullable(live, "fan", WidgetsCommon.readFan());
        putNullable(live, "vent", WidgetsCommon.readVent());
        putNullable(live, "ac", WidgetsCommon.readAc());
        putNullable(live, "recirc", WidgetsCommon.readRecirc());
        putNullable(live, "rearDefrost", WidgetsCommon.readRearDefrost());
        putNullable(live, "frontMaxDefrost", WidgetsCommon.readFrontMaxDefrost());
        putNullable(live, "windshieldHeat", WidgetsCommon.readWindshieldHeat());
        putNullable(live, "wheelHeat", WidgetsCommon.readWheelHeat());
        putNullable(live, "parkingComfort", WidgetsCommon.readParkingComfort());
        putNullable(live, "seatDriver", WidgetsCommon.readSeatHeat(1));
        putNullable(live, "seatPassenger", WidgetsCommon.readSeatHeat(4));
        putFinite(live, "target", WidgetsCommon.readTemp(c));
        o.put("live", live);
        return o;
    }

    private static JSONObject widgetsState(Context c) throws Exception {
        JSONObject o = new JSONObject();
        JSONObject g = new JSONObject();
        g.put("overlayLock", Prefs.overlayLock(c));
        g.put("globalSize", Prefs.widgetsGlobalSize(c));
        g.put("globalSizePct", Prefs.overlayGlobalSizePct(c));
        g.put("glassSizePct", Prefs.glassWidgetSizePct(c));
        g.put("glassIconSizePct", Prefs.glassWidgetIconSizePct(c));
        g.put("titles", Prefs.widgetTitles(c));
        g.put("cardBorder", Prefs.widgetCardBorder(c));
        g.put("buttonBorder", Prefs.widgetButtonBorder(c));
        g.put("accentBoost", Prefs.widgetAccentBoost(c));
        g.put("bgOpacity", Prefs.widgetBgOpacity(c));
        g.put("placement", Prefs.overlayPlacement(c).ordinal());
        g.put("powerOffNoConfirm", Prefs.widgetPowerOffWithoutConfirmation(c));
        g.put("ventDirectionButtons", Prefs.ventDirectionButtons(c));
        g.put("climateFitSizes", Prefs.climateFitSizes(c));
        g.put("iconStyle", Prefs.climateIconStyle(c).name());
        g.put("iconLabels", Prefs.climateIconLabels(c));
        g.put("showVentRecirc", Prefs.showVentRecirc(c));
        g.put("heatingSingleRow", Prefs.heatingSingleRow(c));
        g.put("heatingHideMaxAir", Prefs.heatingHideMaxAir(c));
        g.put("running", OverlayWidgetService.isRunning());
        g.put("hasEnabled", OverlayWidgetService.hasEnabled(c));
        o.put("global", g);

        JSONArray items = new JSONArray();
        boolean global = Prefs.widgetsGlobalSize(c);
        for (String key : OVERLAY_KEYS) {
            JSONObject w = new JSONObject();
            WidgetCatalog.Entry entry = WidgetCatalog.get(key);
            if (entry == null) continue;
            String label;
            if (WidgetsCommon.SIZE_OUTSIDE_TEMP.equals(key)) {
                label = c.getString(R.string.widgets_variant_outside_temp);
            } else {
                label = c.getString(entry.labelRes);
            }
            String alt = alternateFor(key);
            boolean useAlt = alt != null && Prefs.overlayAlternateSelected(c, key, alt);
            String selected = useAlt ? alt : key;
            boolean enabled = Prefs.overlayEnabled(c, key)
                    || (alt != null && Prefs.overlayEnabled(c, alt));
            boolean speed = WidgetsCommon.SIZE_SPEED.equals(key);
            int override = Prefs.overlaySizeOverridePct(c, selected);
            int size = global
                    ? (override > 0 ? override : Prefs.overlayGlobalSizePct(c))
                    : (speed ? Prefs.widgetSizePct(c, selected) : Prefs.overlaySizePct(c, selected));
            boolean vertical = Prefs.overlayVertical(c, selected);
            w.put("key", key);
            w.put("label", label);
            w.put("enabled", enabled);
            w.put("selectedKey", selected);
            if (alt != null) {
                w.put("alt", alt);
                w.put("altLabel", variantLabel(c, key, true));
                w.put("primaryLabel", variantLabel(c, key, false));
                w.put("useAlt", useAlt);
            }
            w.put("size", size);
            w.put("sizeMin", Prefs.WIDGET_SIZE_MIN_PCT);
            w.put("sizeMax", (speed || global) ? Prefs.WIDGET_SIZE_MAX_PCT : 200);
            w.put("override", override);
            w.put("alpha", Prefs.overlayAlphaPct(c, selected));
            w.put("pinned", Prefs.overlayPinned(c, selected));
            w.put("vertical", vertical);
            w.put("hasVertical", WidgetCatalog.verticalLayout(selected) != 0);
            w.put("cells", Prefs.overlayCells(c, selected).name());
            w.put("hasCells", WidgetsCommon.SIZE_VENT.equals(selected)
                    || WidgetsCommon.SIZE_HEATING.equals(selected));
            w.put("hasWideTemp", WidgetsCommon.SIZE_TEMP.equals(key));
            w.put("wideTemp", WidgetsCommon.SIZE_TEMP.equals(key) && !vertical
                    && Prefs.overlayWideTemperature(c));
            w.put("standalone", WidgetsCommon.isStandaloneVehicleButton(selected));
            w.put("iconLabels", Prefs.climateIconLabels(c, selected));
            w.put("iconSizePct", Prefs.climateIconSizePct(c, selected));
            items.put(w);
        }
        o.put("items", items);

        JSONObject clock = new JSONObject();
        clock.put("font", Prefs.clockFont(c));
        clock.put("color", Prefs.clockColor(c));
        clock.put("date", Prefs.clockDate(c));
        clock.put("seconds", Prefs.clockSeconds(c));
        o.put("clock", clock);

        JSONObject speed = new JSONObject();
        speed.put("size", Prefs.widgetSizePct(c, WidgetsCommon.SIZE_SPEED));
        speed.put("mode", Prefs.speedMode(c));
        speed.put("cells", Prefs.overlaySpeedCells(c));
        speed.put("background", Prefs.speedBackground(c));
        speed.put("onLockScreen", Prefs.speedOnLockScreen(c));
        speed.put("color", Prefs.speedColor(c));
        speed.put("showTrip", Prefs.speedShowTrip(c));
        o.put("speed", speed);
        return o;
    }

    private static String variantLabel(Context c, String key, boolean alternate) {
        try {
            if (WidgetsCommon.SIZE_CLOCK.equals(key)) {
                return c.getString(alternate
                        ? R.string.widgets_variant_clock_large : R.string.widgets_variant_clock_regular);
            }
            if (WidgetsCommon.SIZE_OUTSIDE_TEMP.equals(key)) {
                return c.getString(alternate
                        ? R.string.widgets_variant_wide : R.string.widgets_variant_square);
            }
            if (WidgetsCommon.SIZE_VENT.equals(key)) {
                return c.getString(alternate
                        ? R.string.widgets_variant_airflow_fan : R.string.widgets_variant_airflow);
            }
        } catch (Throwable ignored) {
        }
        return alternate ? c.getString(R.string.widgets_variant_clock_large) : "";
    }

    private static JSONObject carSettingsState(Context c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("savedDrive", driveIndex(Prefs.drive(c)));
        o.put("savedRegen", regenIndex(Prefs.regen(c)));
        o.put("autoApply", Prefs.autoApply(c));
        o.put("speedAutoLock", Prefs.speedAutoLock(c));
        o.put("autoLock", Prefs.autoLock(c));
        o.put("autoLockTimeoutSec", Prefs.autoLockTimeoutSec(c));
        o.put("wipersOnLock", Prefs.wipersOnLock(c));
        o.put("windowFollowDoor", Prefs.windowFollowDoor(c));
        o.put("windowFollowPercent", Prefs.windowFollowPercent(c));
        o.put("windowFollowOpposite", Prefs.windowFollowOpposite(c));
        o.put("windowFollowFrontOnly", Prefs.windowFollowFrontOnly(c));
        o.put("comfortRestore", Prefs.comfortRestore(c));
        o.put("lockStatusBar", Prefs.lockStatusBar(c));
        o.put("lockBottomBar", Prefs.lockBottomBar(c));
        o.put("lockMusicTitle", Prefs.lockMusicTitle(c));
        o.put("hideSelf", Prefs.hideSelf(c));
        o.put("lastResult", Prefs.lastResult(c));
        o.put("lastApplied", Prefs.lastApplied(c));

        JSONObject sound = new JSONObject();
        sound.put("enabled", Prefs.engineSoundEnabled(c));
        sound.put("profile", Prefs.engineSoundProfile(c));
        sound.put("volume", Prefs.engineSoundVolume(c));
        o.put("engineSound", sound);

        JSONObject patches = new JSONObject();
        patches.put("rvcBlack", Prefs.rvcBlackBackground(c));
        patches.put("hvacDigital", Prefs.hvacDigital(c));
        patches.put("ttl65", Prefs.ttl65(c));
        patches.put("videoDriver", Prefs.videoDriver(c));
        patches.put("navFix", Prefs.navFix(c));
        patches.put("mediaBridge", Prefs.mediaBridge(c));
        patches.put("hideMicToast", Prefs.hideMicToast(c));
        patches.put("hideUsbIcon", Prefs.hideUsbIcon(c));
        patches.put("hideStatusIconsDuringCall", Prefs.hideStatusIconsDuringCall(c));
        patches.put("fastWidgetResponse", Prefs.fastWidgetResponse(c));
        patches.put("rvcMessage", nullToEmpty(RvcBlackBackground.lastMessage()));
        patches.put("hvacMessage", nullToEmpty(HvacDigitalPatch.lastMessage()));
        patches.put("videoMessage", nullToEmpty(VideoDriver.lastMessage()));
        o.put("patches", patches);
        return o;
    }

    private static JSONObject systemState(Context c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("themeMode", Prefs.themeMode(c));
        o.put("volume", SystemControls.volumePercent(c));
        o.put("muted", SystemControls.isMuted(c));
        o.put("brightness", SystemControls.brightnessPercent(c));
        o.put("bluetooth", SystemControls.bluetoothEnabled(c));
        o.put("statusDate", Prefs.statusDate(c));
        o.put("statusWifiAutoOnBoot", Prefs.wifiAutoOnBoot(c));
        o.put("statusBatteryTenths", Prefs.statusBatteryTenths(c));
        o.put("statusDockEnabled", Prefs.statusDockEnabled(c));
        o.put("statusDockSlots", Prefs.statusDockSlots(c));
        o.put("statusBarAlpha", Prefs.statusBarAlpha(c));
        o.put("screenshotButton", Prefs.screenshotButton(c));
        o.put("taskButton", Prefs.taskButton(c));
        o.put("climateUiVisible", Prefs.climateUiVisible(c));
        o.put("scenariosVisible", Prefs.scenariosVisible(c));
        o.put("splitActive", SplitScreenController.isSplitActive(c));
        o.put("screenCleanSeconds", ScreenCleanActivity.DURATION_SEC);
        JSONArray statuses = new JSONArray();
        for (int i = 0; i < STATUS_KEYS.length; i++) {
            JSONObject s = new JSONObject();
            s.put("key", STATUS_KEYS[i]);
            s.put("enabled", Prefs.statusEnabled(c, STATUS_KEYS[i]));
            statuses.put(s);
        }
        o.put("statuses", statuses);
        JSONArray order = new JSONArray();
        for (String k : Prefs.statusOrder(c)) order.put(k);
        o.put("statusOrder", order);
        return o;
    }

    private static JSONObject journeyState(Context c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("price", TripStoreApi.price(c));
        o.put("record", TripStoreApi.record(c));
        o.put("saveRoutes", TripStoreApi.saveRoutes(c));
        o.put("trips", tail(TripStoreApi.trips(c), 12));
        o.put("charges", tail(TripStoreApi.charges(c), 12));
        try {
            com.ex2tools.iv.journey.JourneyService.LiveTrip lt =
                    com.ex2tools.iv.journey.JourneyService.liveTrip();
            if (lt != null) {
                JSONObject live = new JSONObject();
                live.put("startMs", lt.startMs);
                putNumberOrNull(live, "km", lt.km);
                live.put("maxKmh", lt.maxKmh);
                o.put("liveTrip", live);
            }
        } catch (Throwable ignored) {
        }
        try {
            com.ex2tools.iv.journey.JourneyService.LiveCharge lc =
                    com.ex2tools.iv.journey.JourneyService.liveCharge();
            if (lc != null) {
                JSONObject live = new JSONObject();
                live.put("startMs", lc.startMs);
                putNumberOrNull(live, "addedKwh", lc.addedKwh);
                putNumberOrNull(live, "powerKw", lc.powerKw);
                putNumberOrNull(live, "peakKw", lc.peakKw);
                putNumberOrNull(live, "socStart", lc.socStart);
                putNumberOrNull(live, "socNow", lc.socNow);
                live.put("targetPercent", lc.targetPercent);
                live.put("estimated", lc.estimated);
                o.put("liveCharge", live);
            }
        } catch (Throwable ignored) {
        }
        return o;
    }

    /** Небольшая обёртка над TripStore, чтобы не тащить лишние импорты в шапку. */
    private static final class TripStoreApi {
        static double price(Context c) {
            return com.ex2tools.iv.journey.TripStore.price(c);
        }

        static boolean record(Context c) {
            return com.ex2tools.iv.journey.TripStore.record(c);
        }

        static boolean saveRoutes(Context c) {
            return com.ex2tools.iv.journey.TripStore.saveRoutes(c);
        }

        static JSONArray trips(Context c) {
            return trimTrips(com.ex2tools.iv.journey.TripStore.trips(c));
        }

        static JSONArray charges(Context c) {
            return trimCharges(com.ex2tools.iv.journey.TripStore.charges(c));
        }
    }

    private static JSONArray trimTrips(JSONArray src) {
        JSONArray out = new JSONArray();
        if (src == null) return out;
        for (int i = 0; i < src.length(); i++) {
            JSONObject t = src.optJSONObject(i);
            if (t == null) continue;
            JSONObject o = new JSONObject();
            try {
                for (String k : new String[]{"startMs", "endMs", "km", "kwh", "socStart", "socEnd",
                        "maxKmh", "avgKmh", "valet", "estimated"}) {
                    if (t.has(k)) o.put(k, t.opt(k));
                }
            } catch (Throwable ignored) {
            }
            out.put(o);
        }
        return out;
    }

    private static JSONArray trimCharges(JSONArray src) {
        JSONArray out = new JSONArray();
        if (src == null) return out;
        for (int i = 0; i < src.length(); i++) {
            JSONObject t = src.optJSONObject(i);
            if (t == null) continue;
            JSONObject o = new JSONObject();
            try {
                for (String k : new String[]{"startMs", "endMs", "socStart", "socNow", "addedKwh",
                        "peakKw", "powerKw", "targetPercent", "estimated", "paid", "pricePerKwh"}) {
                    if (t.has(k)) o.put(k, t.opt(k));
                }
            } catch (Throwable ignored) {
            }
            out.put(o);
        }
        return out;
    }

    private static JSONArray tail(JSONArray src, int max) {
        JSONArray out = new JSONArray();
        if (src == null) return out;
        int from = Math.max(0, src.length() - max);
        for (int i = from; i < src.length(); i++) out.put(src.opt(i));
        return out;
    }

    // ---------------------------------------------------------------- helpers

    private static String alternateFor(String key) {
        return switch (key) {
            case WidgetsCommon.SIZE_CLOCK -> WidgetsCommon.SIZE_CLOCK_LARGE;
            case WidgetsCommon.SIZE_OUTSIDE_TEMP -> WidgetsCommon.SIZE_OUTSIDE_TEMP_WIDE;
            case WidgetsCommon.SIZE_VENT -> WidgetsCommon.SIZE_VENT_FAN;
            default -> null;
        };
    }

    private static String gearLabel(int gear) {
        return switch (gear) {
            case CarProps.GEAR_PARK -> "P";
            case CarProps.GEAR_REVERSE -> "R";
            case CarProps.GEAR_NEUTRAL -> "N";
            case CarProps.GEAR_DRIVE -> "D";
            default -> "—";
        };
    }

    private static int driveIndex(int value) {
        if (value == CarProps.DRIVE_ECO) return 0;
        if (value == CarProps.DRIVE_COMFORT) return 1;
        if (value == CarProps.DRIVE_SPORT) return 2;
        return -1;
    }

    private static int regenIndex(int value) {
        if (value == CarProps.REGEN_WEAK) return 0;
        if (value == CarProps.REGEN_MEDIUM) return 1;
        if (value == CarProps.REGEN_STRONG) return 2;
        return -1;
    }

    private interface StringSupplier {
        String get() throws Exception;
    }

    private static String safeLabel(StringSupplier supplier) {
        try {
            String s = supplier.get();
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static double round(double v, int digits) {
        if (!Double.isFinite(v)) return v;
        double f = Math.pow(10, digits);
        return Math.round(v * f) / f;
    }

    private static void putFinite(JSONObject o, String key, float v) {
        try {
            if (Float.isFinite(v)) o.put(key, round(v, 2));
            else o.put(key, JSONObject.NULL);
        } catch (Throwable ignored) {
        }
    }

    private static void putFinite(JSONObject o, String key, double v) {
        try {
            if (Double.isFinite(v)) o.put(key, round(v, 2));
            else o.put(key, JSONObject.NULL);
        } catch (Throwable ignored) {
        }
    }

    private static void putNumberOrNull(JSONObject o, String key, double v) {
        try {
            if (Double.isFinite(v)) o.put(key, round(v, 2));
            else o.put(key, JSONObject.NULL);
        } catch (Throwable ignored) {
        }
    }

    private static void putNullable(JSONObject o, String key, Object value) {
        try {
            o.put(key, value == null ? JSONObject.NULL : value);
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- actions

    public static JSONObject action(Context context, JSONObject req) {
        Context c = context.getApplicationContext();
        String action = req.optString("action", "");
        JSONObject out = new JSONObject();
        try {
            boolean ok = dispatch(c, action, req, out);
            out.put("ok", ok);
            if (!ok && !out.has("error")) out.put("error", "Не удалось: " + action);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(t.getMessage() == null ? t : t.getMessage()));
            } catch (Throwable ignored) {
            }
            LogStore.add(c, "web ui action " + action + " failed: " + t);
        }
        invalidate();
        return out;
    }

    private static boolean dispatch(Context c, String action, JSONObject req, JSONObject out)
            throws Exception {
        switch (action) {
            // ---------------- климат ----------------
            case "climate.enabled": {
                boolean enable = req.optBoolean("value", !Prefs.climateEnabled(c));
                if (Prefs.climateEnabled(c) != enable) {
                    Prefs.setClimateEnabled(c, enable);
                    if (enable) Thermostat.applyTargetNow(c);
                    else Thermostat.restore(c);
                    CabinClimateService.sync(c);
                    LogStore.add(c, "web ui climate: " + (enable ? "on" : "off"));
                }
                return true;
            }
            case "climate.target": {
                float value = (float) req.optDouble("value", Prefs.climateTarget(c));
                value = Math.max(17f, Math.min(32f, value));
                WidgetsCommon.setClimateTarget(c, value);
                return true;
            }
            case "climate.targetStep": {
                float delta = (float) req.optDouble("delta", 0);
                WidgetsCommon.setClimateTarget(c, Prefs.climateTarget(c) + delta);
                return true;
            }
            case "climate.mode": {
                int mode = req.optInt("value", 0) == 1 ? 1 : 0;
                Prefs.setClimateMode(c, mode);
                Thermostat.onSettingsChanged(c);
                return true;
            }
            case "climate.set": {
                String key = req.optString("key", "");
                Object raw = req.opt("value");
                boolean changed = applyClimateSetting(c, key, raw);
                if (!changed) return false;
                Thermostat.onSettingsChanged(c);
                return true;
            }
            case "climate.manual": {
                return applyClimateManual(c, req.optString("channel", ""), req.opt("value"));
            }

            // ---------------- виджеты ----------------
            case "widget.toggle": {
                String key = req.optString("key", "");
                if (!isKnownWidget(key)) return fail(out, "Неизвестный виджет");
                boolean enabled = req.optBoolean("value", false);
                String alt = alternateFor(key);
                if (alt != null) {
                    Prefs.setOverlayVariant(c, key, alt,
                            Prefs.overlayAlternateSelected(c, key, alt), enabled);
                } else {
                    Prefs.setOverlayEnabled(c, key, enabled);
                }
                OverlayWidgetService.sync(c);
                return true;
            }
            case "widget.variant": {
                String key = req.optString("key", "");
                String alt = alternateFor(key);
                if (alt == null) return fail(out, "У виджета нет вариантов");
                Prefs.setOverlayVariant(c, key, alt, req.optBoolean("value", false), true);
                OverlayWidgetService.restart(c);
                return true;
            }
            case "widget.set": {
                return applyWidgetSetting(c, req.optString("key", ""), req.optString("prop", ""),
                        req.opt("value"), out);
            }
            case "widget.global": {
                return applyWidgetGlobal(c, req.optString("key", ""), req.opt("value"), out);
            }

            // ---------------- авто ----------------
            case "car.drive":
            case "car.regen": {
                int idx = req.optInt("value", -1);
                if (idx < 0 || idx > 2) return fail(out, "Недопустимое значение");
                if (!isParked(c)) return fail(out, "Переключение доступно только на передаче P");
                if ("car.drive".equals(action)) {
                    int value = idx == 0 ? CarProps.DRIVE_ECO
                            : idx == 2 ? CarProps.DRIVE_SPORT : CarProps.DRIVE_COMFORT;
                    WidgetsCommon.applyDrive(c, value);
                } else {
                    int value = idx == 0 ? CarProps.REGEN_WEAK
                            : idx == 2 ? CarProps.REGEN_STRONG : CarProps.REGEN_MEDIUM;
                    WidgetsCommon.applyRegen(c, value);
                }
                return true;
            }
            case "car.set": {
                return applyCarSetting(c, req.optString("key", ""), req.opt("value"), out);
            }
            case "car.action": {
                return applyCarAction(c, req.optString("name", ""), out);
            }

            // ---------------- система / ещё ----------------
            case "system.set": {
                return applySystemSetting(c, req.optString("key", ""), req.opt("value"), out);
            }
            case "system.status": {
                String key = req.optString("key", "");
                int idx = Arrays.asList(STATUS_KEYS).indexOf(key);
                if (idx < 0) return fail(out, "Неизвестный индикатор");
                boolean value = req.optBoolean("value", false);
                Prefs.setStatus(c, STATUS_PREF_KEYS[idx], value);
                Prefs.statusOrder(c);
                com.ex2tools.iv.status.StatusIconService.sync(c);
                return true;
            }
            case "system.action": {
                return applySystemAction(c, req.optString("name", ""), req, out);
            }
            case "patch.set": {
                return applyPatch(c, req.optString("key", ""), req.optBoolean("value", false), out);
            }
            case "journey.set": {
                return applyJourneySetting(c, req.optString("key", ""), req.opt("value"), out);
            }
            default:
                return fail(out, "Неизвестное действие");
        }
    }

    private static boolean fail(JSONObject out, String message) {
        try {
            out.put("error", message);
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isKnownWidget(String key) {
        for (String k : OVERLAY_KEYS) if (k.equals(key)) return true;
        return false;
    }

    private static boolean isParked(Context c) {
        try {
            return com.ex2tools.iv.journey.ChargeProbe.sample(c).parked;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean applyClimateSetting(Context c, String key, Object raw) {
        double num = raw instanceof Number ? ((Number) raw).doubleValue()
                : parseDouble(String.valueOf(raw), Double.NaN);
        switch (key) {
            case "tolerance": {
                double[] vals = {0.3, 0.5, 1.0};
                Prefs.setClimateTolerance(c, (float) nearest(vals, num));
                return true;
            }
            case "boostDelta": {
                double[] vals = {2, 3, 4, 5};
                Prefs.setClimateBoostDelta(c, (float) nearest(vals, num));
                return true;
            }
            case "dialOff":
                Prefs.setClimateDialOff(c, clampInt(num, 17, 27));
                return true;
            case "dialMax":
                Prefs.setClimateDialMax(c, clampInt(num, 26, 32));
                return true;
            case "holdAction":
                Prefs.setClimateHoldAction(c, clampInt(num, 0, 3));
                return true;
            case "holdLevel":
                Prefs.setClimateHoldLevel(c, clampInt(num, 1, Thermostat.LEVELS));
                return true;
            case "flexVent": {
                int v = clampInt(num, 0, 8);
                if (v == 5) v = 0;
                Prefs.setClimateFlexVent(c, v);
                return true;
            }
            case "flexVentHold": {
                int v = clampInt(num, 0, 8);
                if (v == 5) v = 0;
                Prefs.setClimateFlexVentHold(c, v);
                return true;
            }
            case "flexFan":
                Prefs.setClimateFlexFan(c, clampInt(num, 0, 7));
                return true;
            case "boostFan":
                Prefs.setClimateBoostFan(c, clampInt(num, 4, 7));
                return true;
            case "noCooling":
                Prefs.setClimateNoCooling(c, asBool(raw));
                return true;
            case "acMode":
                Prefs.setClimateAcMode(c, clampInt(num, 0, 2));
                return true;
            case "recircMode":
                Prefs.setClimateRecircMode(c, clampInt(num, 0, 2));
                return true;
            case "humidityAc": {
                int[] vals = {45, 50, 55, 60, 65, 70, 75, 80};
                Prefs.setClimateHumidityAc(c, nearestInt(vals, num));
                return true;
            }
            case "humidityRecirc": {
                int[] vals = {40, 45, 50, 55, 60, 65, 70};
                Prefs.setClimateHumidityRecirc(c, nearestInt(vals, num));
                return true;
            }
            case "freshMin": {
                int[] vals = {0, 5, 10, 15, 20};
                Prefs.setClimateFreshMin(c, nearestInt(vals, num));
                return true;
            }
            default:
                return false;
        }
    }

    private static boolean applyClimateManual(Context c, String channel, Object raw) throws Exception {
        switch (channel) {
            case "fan":
                WidgetsCommon.setFan(clampInt(asDouble(raw), 0, 7));
                return true;
            case "vent": {
                int v = (int) asDouble(raw);
                if (v != 1 && v != 2 && v != 3 && v != 4 && v != 6) v = 1;
                WidgetsCommon.setVent(v);
                return true;
            }
            case "ac":
                WidgetsCommon.setAc(c, asBool(raw));
                return true;
            case "recirc":
                WidgetsCommon.setRecirc(c, asBool(raw));
                return true;
            case "rearDefrost":
                WidgetsCommon.setRearDefrost(c, asBool(raw));
                return true;
            case "frontMaxDefrost": {
                boolean want = asBool(raw);
                Boolean now = WidgetsCommon.readFrontMaxDefrost();
                if (now == null || now != want) WidgetsCommon.toggleFrontMaxDefrost(c);
                return true;
            }
            case "windshieldHeat":
                WidgetsCommon.setWindshieldHeat(c, asBool(raw));
                return true;
            case "wheelHeat":
                WidgetsCommon.setWheelHeat(c, asBool(raw));
                return true;
            case "wheelHeatLevel":
                WidgetsCommon.setWheelHeatLevel(c, clampInt(asDouble(raw), 0, 3));
                return true;
            case "seatDriver":
                WidgetsCommon.setSeatHeat(c, 1, clampInt(asDouble(raw), 0, 3));
                return true;
            case "seatPassenger":
                WidgetsCommon.setSeatHeat(c, 4, clampInt(asDouble(raw), 0, 3));
                return true;
            case "parkingComfort": {
                boolean on = asBool(raw);
                WidgetsCommon.setParkingComfort(c, on ? 60 : 0, on);
                return true;
            }
            case "parkingComfortToggle":
                WidgetsCommon.toggleParkingComfort(c);
                return true;
            case "target": {
                float v = (float) Math.max(17, Math.min(32, asDouble(raw)));
                WidgetsCommon.setClimateTarget(c, v);
                return true;
            }
            case "climatePower":
                WidgetsCommon.toggleClimate(c);
                return true;
            default:
                return false;
        }
    }

    private static boolean applyWidgetSetting(Context c, String key, String prop, Object raw,
                                              JSONObject out) throws Exception {
        if (!isKnownWidget(key)) return fail(out, "Неизвестный виджет");
        String alt = alternateFor(key);
        String selected = (alt != null && Prefs.overlayAlternateSelected(c, key, alt)) ? alt : key;
        switch (prop) {
            case "size":
                if (Prefs.widgetsGlobalSize(c)) {
                    Prefs.setOverlaySizeOverridePct(c, selected, clampInt(asDouble(raw), 50, 300));
                } else if (WidgetsCommon.SIZE_SPEED.equals(key)) {
                    Prefs.setWidgetSizePct(c, selected, clampInt(asDouble(raw), 50, 300));
                } else {
                    Prefs.setOverlaySizePct(c, selected, clampInt(asDouble(raw), 50, 200));
                }
                break;
            case "sizeAuto":
                Prefs.setOverlaySizeOverridePct(c, selected, -1);
                break;
            case "alpha":
                Prefs.setOverlayAlphaPct(c, selected, clampInt(asDouble(raw), 0, 100));
                break;
            case "pinned":
                Prefs.setOverlayPinned(c, selected, asBool(raw));
                break;
            case "vertical":
                Prefs.setOverlayVertical(c, selected, asBool(raw));
                break;
            case "wideTemp":
                Prefs.setOverlayWideTemperature(c, asBool(raw));
                break;
            case "cells": {
                String name = String.valueOf(raw).toUpperCase(Locale.US);
                Prefs.OverlayCells cells;
                try {
                    cells = Prefs.OverlayCells.valueOf(name);
                } catch (Throwable t) {
                    return fail(out, "Неверный формат");
                }
                Prefs.setOverlayCells(c, selected, cells);
                break;
            }
            case "iconLabels":
                Prefs.setClimateIconLabels(c, selected, asBool(raw));
                break;
            case "iconSize":
                Prefs.setClimateIconSizePct(c, selected,
                        clampInt(asDouble(raw), Prefs.CLIMATE_ICON_MIN_PCT, Prefs.CLIMATE_ICON_MAX_PCT));
                break;
            default:
                return false;
        }
        OverlayWidgetService.restart(c);
        return true;
    }

    private static boolean applyWidgetGlobal(Context c, String key, Object raw, JSONObject out)
            throws Exception {
        switch (key) {
            case "overlayLock":
                Prefs.setOverlayLock(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "globalSize":
                Prefs.setWidgetsGlobalSize(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "globalSizePct":
                Prefs.setOverlayGlobalSizePct(c, clampInt(asDouble(raw), 50, 300));
                OverlayWidgetService.restart(c);
                return true;
            case "glassSizePct":
                Prefs.setGlassWidgetSizePct(c, clampInt(asDouble(raw), 50, 300));
                WidgetUpdateService.sync(c);
                OverlayWidgetService.requestUpdate(c);
                return true;
            case "glassIconSizePct":
                Prefs.setGlassWidgetIconSizePct(c,
                        clampInt(asDouble(raw), Prefs.CLIMATE_ICON_MIN_PCT, Prefs.CLIMATE_ICON_MAX_PCT));
                WidgetUpdateService.sync(c);
                OverlayWidgetService.requestUpdate(c);
                return true;
            case "titles":
                Prefs.setWidgetTitles(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "cardBorder":
                Prefs.setWidgetCardBorder(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "buttonBorder":
                Prefs.setWidgetButtonBorder(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "accentBoost":
                Prefs.setWidgetAccentBoost(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "bgOpacity":
                Prefs.setWidgetBgOpacity(c, clampInt(asDouble(raw), 0, 100));
                WidgetUpdateService.refreshOpacity(c);
                OverlayWidgetService.restart(c);
                return true;
            case "placement": {
                int idx = clampInt(asDouble(raw), 0, Prefs.OverlayPlacement.values().length - 1);
                Prefs.setOverlayPlacement(c, Prefs.OverlayPlacement.values()[idx]);
                OverlayWidgetService.restart(c);
                return true;
            }
            case "powerOffNoConfirm":
                Prefs.setWidgetPowerOffWithoutConfirmation(c, asBool(raw));
                return true;
            case "ventDirectionButtons":
                Prefs.setVentDirectionButtons(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "climateFitSizes":
                Prefs.setClimateFitSizes(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "iconStyle": {
                Prefs.ClimateIconStyle style;
                try {
                    style = Prefs.ClimateIconStyle.valueOf(String.valueOf(raw));
                } catch (Throwable t) {
                    return fail(out, "Неверный стиль иконок");
                }
                Prefs.setClimateIconStyle(c, style);
                OverlayWidgetService.restart(c);
                return true;
            }
            case "iconLabels":
                Prefs.setClimateIconLabels(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "showVentRecirc":
                Prefs.setShowVentRecirc(c, asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "heatingSingleRow":
                Prefs.setHeatingLayout(c, asBool(raw), Prefs.heatingHideMaxAir(c));
                OverlayWidgetService.restart(c);
                return true;
            case "heatingHideMaxAir":
                Prefs.setHeatingLayout(c, Prefs.heatingSingleRow(c), asBool(raw));
                OverlayWidgetService.restart(c);
                return true;
            case "clockFont":
                Prefs.setClockFont(c, clampInt(asDouble(raw), 0, 1));
                ClockWidgetProvider.refreshAll(c);
                OverlayWidgetService.requestUpdate(c);
                return true;
            case "clockColor":
                Prefs.setClockColor(c, clampInt(asDouble(raw), 0, 2));
                ClockWidgetProvider.refreshAll(c);
                OverlayWidgetService.requestUpdate(c);
                return true;
            case "clockDate":
                Prefs.setClockDate(c, asBool(raw));
                ClockWidgetProvider.refreshAll(c);
                OverlayWidgetService.restart(c);
                return true;
            case "clockSeconds":
                Prefs.setClockSeconds(c, asBool(raw));
                ClockWidgetProvider.refreshAll(c);
                OverlayWidgetService.requestUpdate(c);
                return true;
            case "speedMode":
                Prefs.setSpeedMode(c, clampInt(asDouble(raw), 0, 1));
                OverlayWidgetService.requestUpdate(c);
                return true;
            case "speedCells":
                Prefs.setOverlaySpeedCells(c, nearestInt(new int[]{2, 3, 4}, asDouble(raw)));
                OverlayWidgetService.restart(c);
                return true;
            case "speedColor":
                Prefs.setSpeedColor(c, clampInt(asDouble(raw), 0, 2));
                OverlayWidgetService.requestUpdate(c);
                return true;
            case "speedBackground":
                Prefs.setSpeedBackground(c, asBool(raw));
                OverlayWidgetService.requestUpdate(c);
                return true;
            case "speedOnLockScreen":
                Prefs.setSpeedOnLockScreen(c, asBool(raw));
                return true;
            case "speedShowTrip":
                Prefs.setSpeedShowTrip(c, asBool(raw));
                OverlayWidgetService.requestUpdate(c);
                return true;
            default:
                return false;
        }
    }

    private static boolean applyCarSetting(Context c, String key, Object raw, JSONObject out) {
        switch (key) {
            case "autoApply":
                Prefs.setAutoApply(c, asBool(raw));
                break;
            case "speedAutoLock": {
                boolean enable = asBool(raw);
                Prefs.setSpeedAutoLock(c, enable);
                BG.execute(() -> {
                    try {
                        BodyController.get().setSpeedAutoLock(enable);
                    } catch (Throwable t) {
                        LogStore.add(c, "web ui speed auto lock failed: " + t);
                    }
                    invalidate();
                });
                return true;
            }
            case "autoLock":
                Prefs.setAutoLock(c, asBool(raw));
                break;
            case "autoLockTimeoutSec":
                Prefs.setAutoLockTimeoutSec(c, nearestInt(new int[]{30, 60, 300}, asDouble(raw)));
                break;
            case "wipersOnLock":
                Prefs.setWipersOnLock(c, asBool(raw));
                break;
            case "windowFollowDoor":
                Prefs.setWindowFollowDoor(c, asBool(raw));
                break;
            case "windowFollowPercent":
                Prefs.setWindowFollowPercent(c, clampInt(asDouble(raw), 1, 100));
                break;
            case "windowFollowOpposite":
                Prefs.setWindowFollowOpposite(c, asBool(raw));
                break;
            case "windowFollowFrontOnly":
                Prefs.setWindowFollowFrontOnly(c, asBool(raw));
                break;
            case "comfortRestore":
                Prefs.setComfortRestore(c, asBool(raw));
                break;
            case "lockStatusBar":
                Prefs.setLockStatusBar(c, asBool(raw));
                break;
            case "lockBottomBar":
                Prefs.setLockBottomBar(c, asBool(raw));
                break;
            case "lockMusicTitle":
                Prefs.setLockMusicTitle(c, asBool(raw));
                break;
            case "hideSelf":
                Prefs.setHideSelf(c, asBool(raw));
                break;
            case "engineSoundEnabled":
                Prefs.setEngineSoundEnabled(c, asBool(raw));
                break;
            case "engineSoundProfile":
                Prefs.setEngineSoundProfile(c, clampInt(asDouble(raw), 0, 10));
                break;
            case "engineSoundVolume":
                Prefs.setEngineSoundVolume(c, clampInt(asDouble(raw), 0, 100));
                break;
            default:
                return false;
        }
        try {
            AppSync.sync(c);
        } catch (Throwable t) {
            LogStore.add(c, "web ui sync failed: " + t);
        }
        return true;
    }

    private static boolean applyCarAction(Context c, String name, JSONObject out) throws Exception {
        switch (name) {
            case "resetTrip": {
                boolean ok = WidgetsCommon.resetTrip(c);
                if (!ok) return fail(out, "Одометр недоступен");
                return true;
            }
            case "wipersServicePosition":
                BodyController.get().toggleWiperServicePosition();
                return true;
            default:
                return false;
        }
    }

    private static boolean applySystemSetting(Context c, String key, Object raw, JSONObject out) {
        switch (key) {
            case "themeMode": {
                int mode = clampInt(asDouble(raw), 0, 2);
                Prefs.setThemeMode(c, mode);
                try {
                    androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                            mode == 1 ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
                                    : mode == 2 ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
                                    : androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                } catch (Throwable ignored) {
                }
                return true;
            }
            case "volume":
                SystemControls.setVolumePercent(c, clampInt(asDouble(raw), 0, 100));
                return true;
            case "volumeStep":
                SystemControls.stepVolume(c, clampInt(asDouble(raw), -100, 100));
                return true;
            case "mute":
                SystemControls.mute(c, asBool(raw));
                return true;
            case "brightness": {
                int pct = clampInt(asDouble(raw), 0, 100);
                SystemControls.setBrightnessPercent(c, pct);
                return true;
            }
            case "bluetooth": {
                final boolean enable = asBool(raw);
                BG.execute(() -> SystemControls.setBluetoothEnabled(c, enable));
                return true;
            }
            case "statusDate":
                Prefs.setStatusDate(c, asBool(raw));
                com.ex2tools.iv.status.StatusIconService.sync(c);
                return true;
            case "statusWifiAutoOnBoot":
                Prefs.setWifiAutoOnBoot(c, asBool(raw));
                com.ex2tools.iv.status.StatusIconService.sync(c);
                return true;
            case "statusBatteryTenths":
                Prefs.setStatusBatteryTenths(c, asBool(raw));
                com.ex2tools.iv.status.StatusIconService.sync(c);
                return true;
            case "statusDockEnabled":
                Prefs.setStatusDockEnabled(c, asBool(raw));
                com.ex2tools.iv.status.StatusDockSetting.sync(c);
                return true;
            case "statusDockSlots":
                Prefs.setStatusDockSlots(c, clampInt(asDouble(raw), 1, 8));
                com.ex2tools.iv.status.StatusDockSetting.sync(c);
                return true;
            case "statusBarAlpha":
                Prefs.setStatusBarAlpha(c, clampInt(asDouble(raw), 0, 100));
                com.ex2tools.iv.status.StatusIconService.sync(c);
                return true;
            case "screenshotButton":
                Prefs.setScreenshotButton(c, asBool(raw));
                com.ex2tools.iv.screenshot.ScreenshotButtonService.sync(c);
                return true;
            case "taskButton":
                Prefs.setTaskButton(c, asBool(raw));
                com.ex2tools.iv.tasks.TaskManagerButtonService.sync(c);
                return true;
            case "climateUiVisible":
                Prefs.setClimateUiVisible(c, asBool(raw));
                return true;
            case "scenariosVisible":
                Prefs.setScenariosVisible(c, asBool(raw));
                return true;
            case "fastWidgetResponse":
                Prefs.setFastWidgetResponse(c, asBool(raw));
                AppSync.sync(c);
                return true;
            case "statusTest":
                com.ex2tools.iv.status.StatusIconService.test(c);
                return true;
            default:
                return false;
        }
    }

    private static boolean applySystemAction(Context c, String name, JSONObject req, JSONObject out)
            throws Exception {
        switch (name) {
            case "screenClean": {
                Intent i = new Intent(c, ScreenCleanActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return true;
            }
            case "lock": {
                Intent i = new Intent(c, LockActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return true;
            }
            case "splitPanel":
                SplitScreenService.showPanel(c);
                return true;
            case "splitClose":
                SplitScreenController.collapse(c);
                return true;
            case "screenshot":
                ScreenshotTaker.take(c, (ok, message) ->
                        LogStore.add(c, "web ui screenshot: " + ok + " " + message));
                return true;
            case "regenToken":
                Prefs.regenerateWebUiToken(c);
                return true;
            case "stopServer":
                Prefs.setWebUiEnabled(c, false);
                WebUiService.stop(c);
                return true;
            default:
                return false;
        }
    }

    private static boolean applyPatch(Context c, String key, boolean enable, JSONObject out) {
        switch (key) {
            case "rvcBlack":
                BG.execute(() -> {
                    boolean ok = enable ? RvcBlackBackground.apply(c) : RvcBlackBackground.remove(c);
                    if (ok) Prefs.setRvcBlackBackground(c, enable);
                    LogStore.add(c, "web ui rvc black " + enable + " -> " + ok);
                    invalidate();
                });
                return true;
            case "hvacDigital":
                BG.execute(() -> {
                    boolean ok = enable ? HvacDigitalPatch.apply(c) : HvacDigitalPatch.remove(c);
                    if (ok) Prefs.setHvacDigital(c, enable);
                    LogStore.add(c, "web ui hvac digital " + enable + " -> " + ok);
                    invalidate();
                });
                return true;
            case "ttl65":
                BG.execute(() -> {
                    boolean ok = Ttl65.apply(c, enable);
                    if (ok) Prefs.setTtl65(c, enable);
                    LogStore.add(c, "web ui ttl65 " + enable + " -> " + ok);
                    invalidate();
                });
                return true;
            case "videoDriver":
                BG.execute(() -> {
                    boolean ok = VideoDriver.apply(c, enable);
                    if (ok) Prefs.setVideoDriver(c, enable);
                    LogStore.add(c, "web ui video driver " + enable + " -> " + ok);
                    invalidate();
                });
                return true;
            case "navFix":
                Prefs.setNavFix(c, enable);
                if (enable) NavFixService.start(c);
                else NavFixService.stop(c);
                return true;
            case "mediaBridge":
                Prefs.setMediaBridge(c, enable);
                com.ex2tools.iv.media.MediaBridgeService.sync(c);
                return true;
            case "hideMicToast":
                Prefs.setHideMicToast(c, enable);
                MicToastSuppressor.apply(c);
                return true;
            case "hideUsbIcon":
                Prefs.setHideUsbIcon(c, enable);
                com.ex2tools.iv.status.StatusIconService.sync(c);
                return true;
            case "hideStatusIconsDuringCall":
                Prefs.setHideStatusIconsDuringCall(c, enable);
                com.ex2tools.iv.status.StatusIconService.sync(c);
                return true;
            case "fastWidgetResponse":
                Prefs.setFastWidgetResponse(c, enable);
                AppSync.sync(c);
                return true;
            default:
                return false;
        }
    }

    private static boolean applyJourneySetting(Context c, String key, Object raw, JSONObject out) {
        switch (key) {
            case "price":
                com.ex2tools.iv.journey.TripStore.setPrice(c, asDouble(raw));
                return true;
            case "record":
                com.ex2tools.iv.journey.TripStore.setRecord(c, asBool(raw));
                com.ex2tools.iv.journey.JourneyService.sync(c);
                return true;
            case "saveRoutes":
                com.ex2tools.iv.journey.TripStore.setSaveRoutes(c, asBool(raw));
                return true;
            case "clearTrips":
                com.ex2tools.iv.journey.TripStore.clearTrips(c);
                return true;
            case "clearCharges":
                com.ex2tools.iv.journey.TripStore.clearCharges(c);
                return true;
            default:
                return false;
        }
    }

    // ------------------------------------------------------- value conversions

    private static double asDouble(Object raw) {
        if (raw instanceof Number) return ((Number) raw).doubleValue();
        if (raw instanceof Boolean) return ((Boolean) raw) ? 1 : 0;
        return parseDouble(String.valueOf(raw), 0);
    }

    private static boolean asBool(Object raw) {
        if (raw instanceof Boolean) return (Boolean) raw;
        if (raw instanceof Number) return ((Number) raw).doubleValue() != 0;
        String s = String.valueOf(raw).trim().toLowerCase(Locale.US);
        return "true".equals(s) || "1".equals(s) || "on".equals(s) || "yes".equals(s);
    }

    private static double parseDouble(String s, double fallback) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static int clampInt(double v, int min, int max) {
        if (Double.isNaN(v)) return min;
        int i = (int) Math.round(v);
        return Math.max(min, Math.min(max, i));
    }

    private static double nearest(double[] vals, double v) {
        if (Double.isNaN(v)) return vals[0];
        double best = vals[0];
        double bestDiff = Double.MAX_VALUE;
        for (double x : vals) {
            double d = Math.abs(x - v);
            if (d < bestDiff) {
                bestDiff = d;
                best = x;
            }
        }
        return best;
    }

    private static int nearestInt(int[] vals, double v) {
        if (Double.isNaN(v)) return vals[0];
        int best = vals[0];
        double bestDiff = Double.MAX_VALUE;
        for (int x : vals) {
            double d = Math.abs(x - v);
            if (d < bestDiff) {
                bestDiff = d;
                best = x;
            }
        }
        return best;
    }
}
