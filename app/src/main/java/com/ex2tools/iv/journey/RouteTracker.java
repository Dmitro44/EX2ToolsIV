package com.ex2tools.iv.journey;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;

/** Фоновая GPS-запись трека поездки (2 с / 10 м) в HandlerThread. */
public final class RouteTracker {

    private final Context app;
    private final LocationManager manager;
    private HandlerThread thread;
    private RouteTrack track;
    private long tripId;
    private boolean listening;

    private final LocationListener listener = new LocationListener() {
        @Override
        public void onLocationChanged(Location location) {
            onFix(location);
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        @Override
        public void onProviderEnabled(String provider) {
        }

        @Override
        public void onProviderDisabled(String provider) {
        }
    };

    public RouteTracker(Context context) {
        this.app = context.getApplicationContext();
        this.manager = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
    }

    public synchronized long currentTripId() {
        return tripId;
    }

    public synchronized void start(long startMs) {
        if (startMs <= 0L) return;
        if (tripId == startMs && track != null) return;
        stopInternal();
        if (manager == null) return;
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            LogStore.add(app, "journey: GPS permission not granted, route skipped");
            return;
        }
        try {
            thread = new HandlerThread("ex2-route");
            thread.start();
            track = new RouteTrack();
            tripId = startMs;
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 10f,
                    listener, thread.getLooper());
            listening = true;
        } catch (Throwable t) {
            LogStore.add(app, "journey: route start failed: " + t);
            stopInternal();
        }
    }

    public synchronized void stop() {
        stopInternal();
    }

    private void stopInternal() {
        if (manager != null && listening) {
            try {
                manager.removeUpdates(listener);
            } catch (Throwable ignored) {
            }
        }
        listening = false;
        if (thread != null) {
            thread.quitSafely();
            thread = null;
        }
        track = null;
        tripId = 0L;
    }

    private void onFix(Location location) {
        if (location == null || !location.hasAccuracy()) return;
        long age = SystemClock.elapsedRealtime() - location.getElapsedRealtimeNanos() / 1_000_000L;
        if (age > 10000L) return;
        synchronized (this) {
            if (track != null) {
                track.add(SystemClock.elapsedRealtime() - age,
                        location.getLatitude(), location.getLongitude(), location.getAccuracy());
            }
        }
    }

    /** Сохраняет текущий/недавний трек; @return true если файл записан. */
    public synchronized boolean save(Context c, long startMs) {
        if (startMs <= 0L || startMs != tripId || track == null) return false;
        if (!TripStore.saveRoutes(c)) return false;
        if (track.size() < 2) return false;
        boolean ok = TrackStorage.save(c, startMs, track.encode());
        if (ok) LogStore.add(c, "journey: route saved " + startMs + " (" + track.size() + " pts)");
        return ok;
    }

    public synchronized String currentEncoded() {
        return track == null ? "" : track.encode();
    }
}
