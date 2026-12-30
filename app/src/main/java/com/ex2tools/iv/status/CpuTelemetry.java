package com.ex2tools.iv.status;

import android.content.Context;
import android.os.CpuUsageInfo;
import android.os.HardwarePropertiesManager;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FilenameFilter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * CPU load and temperature sampling for the top-bar CPU icon.
 *
 * <p>Ported from Tafi Auto's CpuTelemetry: uses HardwarePropertiesManager when
 * the platform allows it and falls back to /proc/stat + /sys/class/thermal.
 * Values are cached for 3 seconds so the status-bar poll does not heat up the
 * CPU with its own measurements.</p>
 */
public final class CpuTelemetry {

    public static final long SAMPLE_MS = 3000L;
    private static final long MAX_SAMPLE_GAP_MS = 15000L;
    private static final File PROC_STAT = new File("/proc/stat");
    private static final File THERMAL = new File("/sys/class/thermal");

    private static List<File> cpuTemperatureFiles;
    private static boolean hardwareDenied;
    private static CpuUsageInfo[] previousCores;
    private static Counters previousProc;
    private static volatile Reading latest = new Reading(null, null);
    private static long lastSampleAt = -SAMPLE_MS;

    public static final class Reading {
        public final Integer loadPercent;
        public final Integer temperatureCelsius;

        public Reading(Integer loadPercent, Integer temperatureCelsius) {
            this.loadPercent = loadPercent;
            this.temperatureCelsius = temperatureCelsius;
        }
    }

    private static final class Counters {
        final long active;
        final long total;

        Counters(long active, long total) {
            this.active = active;
            this.total = total;
        }
    }

    private CpuTelemetry() {
    }

    public static Reading latest() {
        return latest;
    }

    public static synchronized Reading sample(Context context) {
        long now = SystemClock.elapsedRealtime();
        long gap = now - lastSampleAt;
        if (gap < SAMPLE_MS) return latest;
        lastSampleAt = now;
        boolean interactive = true;
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm != null) interactive = pm.isInteractive();
        } catch (Throwable ignored) {
        }
        if (!interactive) {
            previousProc = null;
            latest = new Reading(null, null);
            return latest;
        }
        if (gap > MAX_SAMPLE_GAP_MS) {
            previousCores = null;
            previousProc = null;
        }
        HardwarePropertiesManager hardware = null;
        if (!hardwareDenied) {
            try {
                hardware = (HardwarePropertiesManager) context.getSystemService(
                        Context.HARDWARE_PROPERTIES_SERVICE);
            } catch (Throwable ignored) {
            }
        }
        latest = new Reading(load(hardware), temperature(hardware));
        return latest;
    }

    private static Integer load(HardwarePropertiesManager hardware) {
        // 1) Штатный HardwarePropertiesManager: getCpuUsages() отдаёт счётчики по ядрам
        //    (нужно разрешение DEVICE_POWER, оно есть у platform-подписи).
        CpuUsageInfo[] cores = readCores(hardware);
        Integer percent = coreLoad(previousCores, cores);
        previousCores = cores;
        if (percent != null) {
            previousProc = null;
            return percent;
        }
        // 2) Fallback: /proc/stat. На Android 9+ system_app обычно не может его читать
        //    (SELinux), поэтому основной путь — getCpuUsages().
        Counters proc = parseProcStat(readLine(PROC_STAT));
        Integer procLoad = procLoad(previousProc, proc);
        previousProc = proc;
        return procLoad;
    }

    private static CpuUsageInfo[] readCores(HardwarePropertiesManager hardware) {
        if (hardware == null) return null;
        try {
            return hardware.getCpuUsages();
        } catch (SecurityException e) {
            hardwareDenied = true;
        } catch (RuntimeException ignored) {
            // Vendor service can be temporarily unavailable.
        }
        return null;
    }

    private static Integer coreLoad(CpuUsageInfo[] previous, CpuUsageInfo[] current) {
        if (previous == null || current == null) return null;
        long active = 0L;
        long total = 0L;
        for (int i = 0; i < Math.min(previous.length, current.length); i++) {
            CpuUsageInfo before = previous[i];
            CpuUsageInfo after = current[i];
            if (before == null || after == null) continue;
            long deltaActive = after.getActive() - before.getActive();
            long deltaTotal = after.getTotal() - before.getTotal();
            if (deltaActive < 0 || deltaTotal <= 0 || deltaActive > deltaTotal) continue;
            active += deltaActive;
            total += deltaTotal;
        }
        return total > 0 ? loadPercent(active, total) : null;
    }

    static Counters parseProcStat(String line) {
        if (line == null) return null;
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 5 || !"cpu".equals(parts[0])) return null;
        long active = 0L;
        long idle = 0L;
        for (int i = 1; i < Math.min(parts.length, 9); i++) {
            try {
                long value = Long.parseLong(parts[i]);
                if (value < 0) return null;
                if (i == 4 || i == 5) idle += value;
                else active += value;
            } catch (NumberFormatException ignored) {
            }
        }
        return new Counters(active, idle + active);
    }

    static Integer procLoad(Counters before, Counters after) {
        if (before == null || after == null) return null;
        return loadPercent(after.active - before.active, after.total - before.total);
    }

    private static Integer loadPercent(long active, long total) {
        if (active < 0 || total <= 0 || active > total) return null;
        return (int) Math.round(active * 100.0d / total);
    }

    private static Integer temperature(HardwarePropertiesManager hardware) {
        float max = Float.NEGATIVE_INFINITY;
        if (hardware != null && !hardwareDenied) {
            try {
                float[] values = hardware.getDeviceTemperatures(
                        HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU,
                        HardwarePropertiesManager.TEMPERATURE_CURRENT);
                if (values != null) {
                    for (float value : values) {
                        if (validTemperature(value)) max = Math.max(max, value);
                    }
                }
            } catch (SecurityException e) {
                hardwareDenied = true;
            } catch (RuntimeException ignored) {
            }
        }
        if (Float.isFinite(max)) return Math.round(max);
        if (cpuTemperatureFiles == null) cpuTemperatureFiles = findCpuTemperatureFiles();
        for (File file : cpuTemperatureFiles) {
            String line = readLine(file);
            if (line == null) continue;
            try {
                float value = Float.parseFloat(line.trim()) / 1000.0f;
                if (validTemperature(value)) max = Math.max(max, value);
            } catch (NumberFormatException ignored) {
            }
        }
        return Float.isFinite(max) ? Integer.valueOf(Math.round(max)) : null;
    }

    private static boolean validTemperature(float value) {
        return value >= -40.0f && value <= 150.0f;
    }

    private static List<File> findCpuTemperatureFiles() {
        List<File> files = new ArrayList<>();
        try {
            File[] zones = THERMAL.listFiles(new FilenameFilter() {
                @Override
                public boolean accept(File dir, String name) {
                    return name.startsWith("thermal_zone");
                }
            });
            if (zones == null) return files;
            for (File zone : zones) {
                String type = readLine(new File(zone, "type"));
                if (type != null && type.trim().toLowerCase(Locale.ROOT).startsWith("cpu")) {
                    files.add(new File(zone, "temp"));
                }
            }
        } catch (SecurityException ignored) {
        }
        return files;
    }

    private static String readLine(File file) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(file));
            return reader.readLine();
        } catch (IOException | SecurityException e) {
            return null;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
