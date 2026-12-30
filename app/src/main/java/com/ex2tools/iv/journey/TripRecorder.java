package com.ex2tools.iv.journey;

import org.json.JSONObject;

/** Автоматическое определение поездок и зарядных сессий по 10-секундным пробам. */
public final class TripRecorder {

    public interface Listener {
        void onTripEnded(JSONObject trip);
        void onChargeEnded(JSONObject charge);
    }

    private static final long MAX_STEP_MS = 30000L;
    /** Стоянка (P / скорость ≤ 3 км/ч) завершает поездку: быстрее, чтобы запись
     *  успела сохраниться, даже если водитель сразу вышел из машины. */
    public static final long PARKED_ENDS_TRIP_MS = 12000L;
    /** Пауза без тока зарядки, после которой сессия закрывается. */
    public static final long CHARGE_END_HOLD_MS = 20000L;
    private static final long SLEPT_MS = 300000L;
    private static final long TRIP_MIN_MS = 120000L;
    private static final double TRIP_MIN_KM = 0.1;
    private static final double MOVING_KMH = 3.0;

    private final Listener listener;
    private long lastMs;
    private double lastSoc = Double.NaN;
    private double lastOdo = Double.NaN;
    private long lastSocMs;

    private boolean inTrip;
    private long tripStartMs;
    private double tripSocStart = Double.NaN;
    private double tripSoeStart = Double.NaN;
    private double tripOdoStart = Double.NaN;
    private double integratedKm;
    private int maxKmh;
    private long parkedSince;
    private ChargeProbe.Sample lastSample;

    private boolean charging;
    private long chargeStartMs;
    private long chargeStoppedSince;
    private double chargeSocStart = Double.NaN;
    private double chargeSocNow = Double.NaN;
    private double addedKwh;
    private double peakKw = Double.NaN;
    private double chargePowerKw = Double.NaN;
    private boolean chargeEstimated;
    private int chargeTargetPercent = 100;

    public TripRecorder(Listener listener) {
        this.listener = listener;
    }

    /** Восстанавливает последние SOC/одометр из "nowMs;soc;odo". */
    public void restore(String raw) {
        if (raw == null) return;
        String[] p = raw.split(";");
        if (p.length < 3) return;
        try {
            long at = Long.parseLong(p[0].trim());
            double soc = Double.parseDouble(p[1].trim());
            double odo = Double.parseDouble(p[2].trim());
            if (at > 0) lastSocMs = at;
            if (Double.isFinite(soc) && soc >= 0 && soc <= 100) lastSoc = soc;
            if (Double.isFinite(odo) && odo >= 0) lastOdo = odo;
        } catch (Throwable ignored) {
        }
    }

    public boolean tripInProgress() {
        return inTrip;
    }

    public long tripStartMs() {
        return inTrip ? tripStartMs : 0L;
    }

    /** Текущий пробег активной поездки (км) для live-статуса. */
    public double liveKm() {
        return inTrip ? integratedKm : 0.0;
    }

    public int liveMaxKmh() {
        return inTrip ? maxKmh : 0;
    }

    /** Момент начала стоянки (0 — ещё едем). */
    public long liveParkedSince() {
        return inTrip ? parkedSince : 0L;
    }

    public boolean chargeInProgress() {
        return charging;
    }

    // --- live-состояние активной зарядной сессии ---
    public long liveChargeStartMs() {
        return charging ? chargeStartMs : 0L;
    }

    /** Момент пропадания тока зарядки (0 — зарядка идёт). */
    public long liveChargeStoppedSince() {
        return charging ? chargeStoppedSince : 0L;
    }

    public double liveChargeAddedKwh() {
        return charging ? addedKwh : 0.0;
    }

    public double liveChargePowerKw() {
        return charging ? chargePowerKw : Double.NaN;
    }

    public double liveChargePeakKw() {
        return charging ? peakKw : Double.NaN;
    }

    public double liveChargeSocStart() {
        return charging ? chargeSocStart : Double.NaN;
    }

    public double liveChargeSocNow() {
        return charging ? chargeSocNow : Double.NaN;
    }

    public int liveChargeTargetPct() {
        return chargeTargetPercent;
    }

    public boolean liveChargeEstimated() {
        return charging && chargeEstimated;
    }

    public double lastSoc() {
        return lastSoc;
    }

    public double lastOdo() {
        return lastOdo;
    }

    public void update(ChargeProbe.Sample s) {
        if (s == null) return;
        lastSample = s;
        long now = s.nowMs;
        long dt = lastMs == 0L ? 0L : now - lastMs;
        double jMax = Math.max(0.0, Math.min(MAX_STEP_MS, (double) dt));
        lastMs = now;
        double speed = Double.isFinite(s.speedKmh) ? Math.abs(s.speedKmh) : 0.0;
        double dKm = jMax * speed / 3_600_000.0;
        double energyByLevel = energyByLevel(s);
        boolean gap = dt >= SLEPT_MS;

        trackTrip(s, now, speed, dKm);
        trackCharge(s, now, jMax, gap, energyByLevel);

        if (Double.isFinite(s.socPercent)) {
            lastSoc = s.socPercent;
            lastSocMs = now;
        }
        if (Double.isFinite(s.odometerKm)) lastOdo = s.odometerKm;
    }

    private double energyByLevel(ChargeProbe.Sample s) {
        if (Double.isFinite(s.socPercent) && Double.isFinite(lastSoc)
                && s.socPercent > lastSoc) {
            return (s.socPercent - lastSoc) / 100.0 * JourneyMath.BATTERY_KWH;
        }
        return 0.0;
    }

    private void trackTrip(ChargeProbe.Sample s, long now, double v, double dKm) {
        boolean moving = !s.parked || v > MOVING_KMH;
        if (!inTrip) {
            if (moving && (v > MOVING_KMH || Boolean.TRUE.equals(s.switchedOn))) {
                inTrip = true;
                tripStartMs = now;
                tripSocStart = s.socPercent;
                tripSoeStart = s.soeKwh;
                tripOdoStart = s.odometerKm;
                integratedKm = 0.0;
                maxKmh = 0;
                parkedSince = 0L;
            }
            return;
        }
        integratedKm += dKm;
        if (Double.isFinite(v)) maxKmh = Math.max(maxKmh, (int) Math.round(v));
        boolean stopped = Boolean.FALSE.equals(s.switchedOn) && v <= MOVING_KMH;
        if (moving && !stopped) {
            parkedSince = 0L;
            return;
        }
        if (parkedSince == 0L) parkedSince = now;
        if (!stopped && now - parkedSince < PARKED_ENDS_TRIP_MS) return;

        finishTrip(s, parkedSince);
    }

    /**
     * Досрочно завершить активную поездку (выключение записи или остановка
     * сервиса), чтобы не потерять уже пройденный путь.
     */
    public void flushActive(ChargeProbe.Sample s, long endMs) {
        ChargeProbe.Sample sample = s != null ? s : lastSample;
        if (inTrip && sample != null) {
            long closeAt = parkedSince > 0L ? parkedSince : endMs;
            finishTrip(sample, closeAt);
        }
        if (charging) {
            long closeAt = chargeStoppedSince > 0L ? chargeStoppedSince : endMs;
            closeCharge(closeAt, sample != null ? sample.socPercent : chargeSocNow);
        }
    }

    private void finishTrip(ChargeProbe.Sample s, long endMs) {
        double km;
        double dOdo = (Double.isFinite(s.odometerKm) && Double.isFinite(tripOdoStart))
                ? s.odometerKm - tripOdoStart : Double.NaN;
        if (Double.isFinite(dOdo) && dOdo >= 2.0 && dOdo < 1500.0) km = dOdo;
        else km = integratedKm;
        double kwh = Double.NaN;
        boolean estimated = false;
        if (Double.isFinite(tripSoeStart) && Double.isFinite(s.soeKwh)) {
            kwh = Math.max(0.0, tripSoeStart - s.soeKwh);
        } else if (Double.isFinite(tripSocStart) && Double.isFinite(s.socPercent)) {
            kwh = Math.max(0.0, (tripSocStart - s.socPercent) / 100.0 * JourneyMath.BATTERY_KWH);
            estimated = true;
        }
        inTrip = false;
        parkedSince = 0L;
        if (km >= TRIP_MIN_KM || endMs - tripStartMs >= TRIP_MIN_MS) {
            JSONObject trip = new JSONObject();
            try {
                trip.put("startMs", tripStartMs);
                trip.put("endMs", endMs);
                trip.put("km", JourneyMath.round(km, 1));
                putNumber(trip, "kwh", kwh, 2);
                putIntOrNull(trip, "socStart", tripSocStart);
                putIntOrNull(trip, "socEnd", s.socPercent);
                trip.put("maxKmh", maxKmh);
                double hours = Math.max(0.0, (endMs - tripStartMs) / 3_600_000.0);
                trip.put("avgKmh", hours > 0.0 ? Math.round(km / hours) : 0);
                trip.put("valet", false);
                if (estimated) trip.put("estimated", true);
                trip.put("route", false);
            } catch (Throwable ignored) {
            }
            if (listener != null) listener.onTripEnded(trip);
        }
    }

    private void trackCharge(ChargeProbe.Sample s, long now, double jMax, boolean gap,
                             double energyByLevel) {
        long j3 = (long) jMax;
        if (charging && gap) {
            addedKwh += energyByLevel;
            chargeEstimated = true;
            j3 = 0L;
        }
        if (!charging && lastSocMs > 0L && now - lastSocMs >= SLEPT_MS
                && Double.isFinite(s.socPercent) && Double.isFinite(lastSoc)
                && (!Double.isFinite(s.odometerKm) || !Double.isFinite(lastOdo)
                || Math.abs(s.odometerKm - lastOdo) < 1.0)
                && energyByLevel > 0.0 && (s.socPercent - lastSoc) >= 2.0) {
            charging = true;
            chargeEstimated = true;
            chargeStartMs = lastSocMs;
            chargeSocStart = lastSoc;
            chargeSocNow = s.socPercent;
            addedKwh = energyByLevel;
            peakKw = Double.NaN;
            chargePowerKw = Double.NaN;
            chargeTargetPercent = 100;
            j3 = 0L;
            if (!s.activelyCharging) {
                closeCharge(now, s.socPercent);
            }
        }
        if (s.activelyCharging) {
            chargeStoppedSince = 0L;
            if (!charging) {
                charging = true;
                chargeStartMs = now;
                chargeSocStart = s.socPercent;
                chargeSocNow = s.socPercent;
                addedKwh = 0.0;
                peakKw = Double.NaN;
                chargePowerKw = Double.NaN;
                chargeEstimated = false;
                chargeTargetPercent = 100;
            }
            if (Double.isFinite(s.powerKw) && Math.abs(s.powerKw) < 250.0) {
                chargePowerKw = Math.abs(s.powerKw);
                if (!Double.isFinite(peakKw) || chargePowerKw > peakKw) peakKw = chargePowerKw;
                if (j3 > 0L) addedKwh += chargePowerKw * (j3 / 3_600_000.0);
            }
            if (!Double.isFinite(chargeSocStart)) chargeSocStart = s.socPercent;
            if (Double.isFinite(s.socPercent)) chargeSocNow = s.socPercent;
            chargeTargetPercent = Math.max(50, Math.min(100, s.chargeLimitPercent));
        } else if (charging) {
            if (chargeStoppedSince == 0L) chargeStoppedSince = now;
            if (now - chargeStoppedSince >= CHARGE_END_HOLD_MS) {
                closeCharge(chargeStoppedSince, s.socPercent);
            }
        }
    }

    private void closeCharge(long endMs, double socNow) {
        JSONObject charge = new JSONObject();
        try {
            charge.put("startMs", chargeStartMs);
            charge.put("endMs", endMs);
            putIntOrNull(charge, "socStart", chargeSocStart);
            putIntOrNull(charge, "socNow", Double.isFinite(socNow) ? socNow : chargeSocNow);
            charge.put("addedKwh", JourneyMath.round(addedKwh, 2));
            putNumber(charge, "peakKw", peakKw, 1);
            putNumber(charge, "powerKw", chargePowerKw, 1);
            charge.put("targetPercent", chargeTargetPercent);
            if (chargeEstimated) charge.put("estimated", true);
        } catch (Throwable ignored) {
        }
        charging = false;
        chargeStoppedSince = 0L;
        if (listener != null) listener.onChargeEnded(charge);
    }

    private static void putNumber(JSONObject o, String key, double value, int digits)
            throws Exception {
        if (Double.isFinite(value)) o.put(key, JourneyMath.round(value, digits));
        else o.put(key, JSONObject.NULL);
    }

    private static void putIntOrNull(JSONObject o, String key, double value) throws Exception {
        if (Double.isFinite(value)) o.put(key, (int) Math.round(value));
        else o.put(key, JSONObject.NULL);
    }
}
