package com.ex2tools.iv.journey;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.R;

import org.json.JSONObject;

/** Фоновый журнал «Поездки»: авто-поездки, зарядные сессии, GPS-треки. */
public final class JourneyService extends Service {

    private static final long TICK_MS = 4_000L;
    private static final long LIVE_TTL_MS = 30_000L;

    private static volatile LiveTrip liveTrip;
    private static volatile LiveCharge liveCharge;

    /** Live-снимок активной зарядной сессии для вкладки «Зарядка». */
    public static final class LiveCharge {
        public final long startMs;
        public final long updatedAt;
        public final long stoppedSince;
        public final double addedKwh;
        public final double powerKw;
        public final double peakKw;
        public final double socStart;
        public final double socNow;
        public final int targetPercent;
        public final boolean estimated;

        LiveCharge(long startMs, long updatedAt, long stoppedSince, double addedKwh,
                   double powerKw, double peakKw, double socStart, double socNow,
                   int targetPercent, boolean estimated) {
            this.startMs = startMs;
            this.updatedAt = updatedAt;
            this.stoppedSince = stoppedSince;
            this.addedKwh = addedKwh;
            this.powerKw = powerKw;
            this.peakKw = peakKw;
            this.socStart = socStart;
            this.socNow = socNow;
            this.targetPercent = targetPercent;
            this.estimated = estimated;
        }
    }

    /** Активная зарядка или null, если её нет (или сервис давно не тикал). */
    public static LiveCharge liveCharge() {
        LiveCharge l = liveCharge;
        if (l == null) return null;
        if (System.currentTimeMillis() - l.updatedAt > LIVE_TTL_MS) return null;
        return l;
    }

    /** Live-снимок активной поездки для экрана «Поездки» (null — поездки нет). */
    public static final class LiveTrip {
        public final long startMs;
        public final long updatedAt;
        public final double km;
        public final int maxKmh;
        public final long parkedSince;

        LiveTrip(long startMs, long updatedAt, double km, int maxKmh, long parkedSince) {
            this.startMs = startMs;
            this.updatedAt = updatedAt;
            this.km = km;
            this.maxKmh = maxKmh;
            this.parkedSince = parkedSince;
        }
    }

    /** Активная поездка или null, если записи нет (или сервис давно не тикал). */
    public static LiveTrip liveTrip() {
        LiveTrip l = liveTrip;
        if (l == null) return null;
        if (System.currentTimeMillis() - l.updatedAt > LIVE_TTL_MS) return null;
        return l;
    }

    private volatile boolean running;
    private Thread worker;
    private TripRecorder recorder;
    private RouteTracker route;

    public static void sync(Context c) {
        if (TripStore.record(c)) start(c);
        else stop(c);
    }

    public static void start(Context c) {
        try {
            ContextCompat.startForegroundService(c, new Intent(c, JourneyService.class));
        } catch (Throwable t) {
            LogStore.add(c, "journey: start failed: " + t);
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, JourneyService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NotificationHelper.ID_JOURNEY,
                NotificationHelper.journey(this, getString(R.string.journey_notification_text)));
        running = true;
        route = new RouteTracker(this);
        recorder = new TripRecorder(new TripRecorder.Listener() {
            @Override
            public void onTripEnded(JSONObject trip) {
                long start = JourneyMath.optLong(trip, "startMs", 0L);
                boolean saved = route != null && route.save(JourneyService.this, start);
                try {
                    trip.put("route", saved);
                } catch (Throwable ignored) {
                }
                TripStore.addTrip(JourneyService.this, trip);
                LogStore.add(JourneyService.this, "journey: trip saved " + trip);
            }

            @Override
            public void onChargeEnded(JSONObject charge) {
                TripStore.addCharge(JourneyService.this, charge);
                LogStore.add(JourneyService.this, "journey: charge saved " + charge);
            }
        });
        recorder.restore(TripStore.lastSeenRaw(this));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!TripStore.record(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker == null) {
            worker = new Thread(this::runLoop, "ex2-journey");
            worker.start();
        }
        return START_STICKY;
    }

    private void runLoop() {
        ChargeProbe.Sample lastSample = null;
        while (running && TripStore.record(this)) {
            ChargeProbe.Sample sample = null;
            try {
                sample = ChargeProbe.sample(this);
                lastSample = sample;
                recorder.update(sample);
                if (recorder.tripInProgress()) {
                    route.start(recorder.tripStartMs());
                    liveTrip = new LiveTrip(recorder.tripStartMs(), System.currentTimeMillis(),
                            recorder.liveKm(), recorder.liveMaxKmh(), recorder.liveParkedSince());
                } else {
                    route.stop();
                    liveTrip = null;
                }
                if (recorder.chargeInProgress()) {
                    liveCharge = new LiveCharge(recorder.liveChargeStartMs(),
                            System.currentTimeMillis(), recorder.liveChargeStoppedSince(),
                            recorder.liveChargeAddedKwh(), recorder.liveChargePowerKw(),
                            recorder.liveChargePeakKw(), recorder.liveChargeSocStart(),
                            recorder.liveChargeSocNow(), recorder.liveChargeTargetPct(),
                            recorder.liveChargeEstimated());
                } else {
                    liveCharge = null;
                }
                if (sample != null) {
                    TripStore.saveLastSeen(this, sample.nowMs,
                            recorder.lastSoc(), recorder.lastOdo());
                }
                updateNotification();
            } catch (Throwable t) {
                LogStore.add(this, "journey loop error: " + t);
            }
            try {
                Thread.sleep(TICK_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        // Досрочно закрываем активную поездку, чтобы она не потерялась при
        // выключении записи/остановке сервиса (например, сразу после остановки).
        try {
            if (recorder.tripInProgress()) {
                recorder.flushActive(lastSample, System.currentTimeMillis());
            }
        } catch (Throwable t) {
            LogStore.add(this, "journey flush error: " + t);
        }
        liveTrip = null;
        liveCharge = null;
        try {
            if (route != null) route.stop();
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            String text;
            if (recorder.chargeInProgress()) {
                double kw = recorder.liveChargePowerKw();
                double soc = recorder.liveChargeSocNow();
                text = getString(R.string.journey_notification_charging_live,
                        JourneyMath.number(recorder.liveChargeAddedKwh()),
                        Double.isFinite(kw) ? JourneyMath.number(kw) : "—",
                        Double.isFinite(soc) ? (int) Math.round(soc) : 0);
            } else if (recorder.tripInProgress()) {
                long mins = Math.max(0L,
                        (System.currentTimeMillis() - recorder.tripStartMs()) / 60_000L);
                text = getString(R.string.journey_notification_trip_live,
                        JourneyMath.number(recorder.liveKm()), mins);
            } else {
                text = getString(R.string.journey_notification_text);
            }
            nm.notify(NotificationHelper.ID_JOURNEY,
                    NotificationHelper.journey(this, text));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        Thread w = worker;
        worker = null;
        if (w != null) {
            w.interrupt();
            try {
                // Даём воркеру завершить активную поездку и сохранить маршрут.
                w.join(1500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        liveTrip = null;
        liveCharge = null;
        try {
            if (route != null) route.stop();
        } catch (Throwable ignored) {
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NotificationHelper.ID_JOURNEY);
        } catch (Throwable ignored) {
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
