package com.ex2tools.iv.journey;

import java.util.ArrayList;
import java.util.List;

/** GPS-трек поездки: фильтры, прореживание и компактное ASCII-кодирование Tafi. */
public final class RouteTrack {

    private static final double FIRST_STEP_M = 15.0;
    private static final double MAX_ACCURACY_M = 60.0;
    private static final double MAX_KMH = 250.0;
    private static final int MAX_POINTS = 800;
    private static final double EARTH_R_M = 6_371_008.8;

    private final List<double[]> points = new ArrayList<>();
    private double stepM = FIRST_STEP_M;
    private long lastMs;

    public int size() {
        return points.size();
    }

    public List<double[]> points() {
        return points;
    }

    /** @return true если точка принята. */
    public boolean add(long tMs, double lat, double lon, float accuracyM) {
        if (!Double.isFinite(lat) || !Double.isFinite(lon)) return false;
        if (Math.abs(lat) > 90.0 || Math.abs(lon) > 180.0) return false;
        if (lat == 0.0 && lon == 0.0) return false;
        if (!(accuracyM > 0f) || accuracyM > MAX_ACCURACY_M) return false;
        if (!points.isEmpty()) {
            double[] last = points.get(points.size() - 1);
            double dist = meters(last[0], last[1], lat, lon);
            if (dist < stepM) return false;
            long dt = tMs - lastMs;
            if (dt <= 0L) return false;
            double kmh = (dist / 1000.0) / (dt / 3_600_000.0);
            if (!(kmh <= MAX_KMH)) return false;
        }
        points.add(new double[]{lat, lon});
        lastMs = tMs;
        if (points.size() > MAX_POINTS) thin();
        return true;
    }

    private void thin() {
        List<double[]> kept = new ArrayList<>();
        for (int i = 0; i < points.size(); i += 2) kept.add(points.get(i));
        double[] last = points.get(points.size() - 1);
        double[] tail = kept.get(kept.size() - 1);
        if (tail[0] != last[0] || tail[1] != last[1]) kept.add(last);
        points.clear();
        points.addAll(kept);
        stepM *= 2.0;
    }

    public static double meters(double aLat, double aLon, double bLat, double bLon) {
        double p1 = Math.toRadians(aLat);
        double p2 = Math.toRadians(bLat);
        double dp = Math.toRadians(bLat - aLat);
        double dl = Math.toRadians(bLon - aLon);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2.0 * EARTH_R_M * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    public String encode() {
        StringBuilder out = new StringBuilder(points.size() * 6);
        long prevLat = 0L;
        long prevLon = 0L;
        for (double[] p : points) {
            long latInt = Math.round(p[0] * 1e5);
            long lonInt = Math.round(p[1] * 1e5);
            number((int) (latInt - prevLat), out);
            number((int) (lonInt - prevLon), out);
            prevLat = latInt;
            prevLon = lonInt;
        }
        return out.toString();
    }

    private static void number(int v, StringBuilder out) {
        long z = ((long) v << 1) ^ (v >> 31);
        while (z >= 32L) {
            out.append((char) ((32L | (z & 31L)) + 63L));
            z >>>= 5;
        }
        out.append((char) (z + 63L));
    }

    public static List<double[]> decode(String data) {
        List<double[]> out = new ArrayList<>();
        if (data == null || data.isEmpty()) return out;
        long lat = 0L;
        long lon = 0L;
        boolean latNext = true;
        int i = 0;
        while (i < data.length()) {
            int shift = 0;
            long z = 0L;
            boolean done = false;
            while (i < data.length()) {
                int c = data.charAt(i++);
                if (c < 63) return out;
                int part = c - 63;
                z |= ((long) (part & 31)) << shift;
                if (part < 32) {
                    done = true;
                    break;
                }
                shift += 5;
                if (shift > 40) break;
            }
            if (!done) break;
            long v = (z >>> 1) ^ -(z & 1L);
            if (latNext) {
                lat += v;
            } else {
                lon += v;
                out.add(new double[]{lat / 1e5, lon / 1e5});
            }
            latNext = !latNext;
        }
        return out;
    }
}
