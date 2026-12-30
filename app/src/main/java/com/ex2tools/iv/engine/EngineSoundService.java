package com.ex2tools.iv.engine;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Process;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.journey.ChargeProbe;
import com.ex2tools.iv.vehicle.VhalGateway;

import java.util.Locale;

/**
 * Фоновый сервис Engine Sound: синтезирует звук двигателя в салон по
 * мгновенной мощности ВВБ ({@link ChargeProbe#instantPowerKw}) и скорости.
 *
 * <p>Включается/выключается вручную тумблером в «Звуках», без автозапуска на
 * ходу. Вывод — AudioTrack (48 кГц, моно, 16 бит, USAGE_MEDIA, low-latency),
 * без запроса аудио-фокуса, чтобы не глушить музыку. Никаких системных патчей
 * и сети.</p>
 */
public final class EngineSoundService extends Service {

    private static final long TICK_MS = 100L;
    private static final long NOTIFY_MS = 900L;
    private static final int FRAMES = 960; // 20 мс при 48 кГц

    private static volatile boolean running;
    private static volatile String lastStatus = "";

    private final EngineSynth synth = new EngineSynth();
    private volatile boolean active;
    private Thread audioThread;

    private HandlerThread controlThread;
    private Handler control;

    private volatile int profile;
    private volatile int volume = 50;
    private volatile double powerKw = Double.NaN;
    private volatile float speedKmh;
    private volatile boolean parked = true;

    private long lastNotifyAt;
    private String lastNotifyText = "";
    private long lastTelemetryLogAt;

    /** Включает/выключает сервис по prefs (вызывается из AppSync, BootReceiver, UI). */
    public static void sync(Context context) {
        Context app = context.getApplicationContext();
        try {
            if (Prefs.engineSoundEnabled(app)) {
                ContextCompat.startForegroundService(app,
                        new Intent(app, EngineSoundService.class));
            } else {
                app.stopService(new Intent(app, EngineSoundService.class));
            }
        } catch (Throwable t) {
            LogStore.add(app, "engine sound sync failed: " + t);
        }
    }

    public static boolean isRunning() {
        return running;
    }

    /** Строка статуса для экрана «Звуки»: профиль, мощность, скорость, обороты. */
    public static String statusLine(Context c) {
        String s = lastStatus;
        if (s != null && !s.isEmpty()) return s;
        return c.getString(Prefs.engineSoundEnabled(c)
                ? R.string.engine_sound_starting : R.string.engine_sound_off);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        startForeground(NotificationHelper.ID_ENGINE, NotificationHelper.engineSound(this,
                getString(R.string.engine_sound_starting)));
        reloadSettings();
        synth.setProfile(profile);
        active = true;
        controlThread = new HandlerThread("ex2-engine-ctl");
        controlThread.start();
        control = new Handler(controlThread.getLooper());
        control.post(tick);
        audioThread = new Thread(this::audioLoop, "ex2-engine-audio");
        audioThread.setDaemon(true);
        audioThread.start();
        LogStore.add(this, "engine sound: service created, profile="
                + EngineSynth.profileName(profile) + " vol=" + volume);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Prefs.engineSoundEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Handler h = control;
        if (h != null) h.post(this::reloadSettings);
        return START_STICKY;
    }

    private void reloadSettings() {
        try {
            int p = Math.max(0, Math.min(EngineSynth.PROFILE_COUNT - 1,
                    Prefs.engineSoundProfile(this)));
            if (p != profile) {
                profile = p;
                synth.setProfile(p);
                LogStore.add(this, "engine sound: profile -> " + EngineSynth.profileName(p));
            } else {
                profile = p;
            }
            volume = Math.max(0, Math.min(100, Prefs.engineSoundVolume(this)));
        } catch (Throwable t) {
            LogStore.add(this, "engine sound settings failed: " + t);
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            if (!Prefs.engineSoundEnabled(EngineSoundService.this)) {
                stopSelf();
                return;
            }
            readTelemetry();
            reloadSettings();
            synth.setInput((float) powerKw, speedKmh, parked);
            updateNotification();
            Handler h = control;
            if (h != null) h.postDelayed(this, TICK_MS);
        }
    };

    private void readTelemetry() {
        try {
            VhalGateway g = VhalGateway.get();
            try {
                g.ensure(this);
            } catch (Throwable ignored) {
            }
            double kw = ChargeProbe.instantPowerKw(this);
            powerKw = Double.isFinite(kw) ? kw : 0.0;
            float v = g.readFloat(CarProps.PERF_VEHICLE_SPEED, 0);
            if (!Float.isFinite(v)) {
                float esc = g.readFloat(CarProps.ESC_SPEED, 0);
                if (Float.isFinite(esc)) v = esc * 0.05625f;
            }
            if (Float.isFinite(v)) speedKmh = Math.abs(v);
            Integer gear = null;
            try {
                int gi = g.readInt(CarProps.GEAR, 0);
                if (gi != Integer.MIN_VALUE) gear = gi;
            } catch (Throwable ignored) {
            }
            Integer vendorGear = null;
            try {
                int gi = g.readInt(CarProps.GEAR_SELECTION_VENDOR, 0);
                if (gi != Integer.MIN_VALUE) vendorGear = gi;
            } catch (Throwable ignored) {
            }
            parked = (gear != null && gear == CarProps.GEAR_PARK)
                    || (vendorGear != null && vendorGear == CarProps.GEAR_SELECTION_VENDOR_PARK);
            long now = System.currentTimeMillis();
            if (now - lastTelemetryLogAt >= 60_000L) {
                lastTelemetryLogAt = now;
                LogStore.add(this, String.format(Locale.US,
                        "engine sound: pwr=%.1f kW speed=%.1f km/h parked=%s profile=%s vol=%d",
                        powerKw, speedKmh, parked,
                        EngineSynth.profileName(profile), volume));
            }
        } catch (Throwable t) {
            long now = System.currentTimeMillis();
            if (now - lastTelemetryLogAt >= 30_000L) {
                lastTelemetryLogAt = now;
                LogStore.add(this, "engine sound telemetry failed: " + t);
            }
        }
    }

    private void updateNotification() {
        try {
            float rpm = synth.rpm();
            String text = getString(R.string.engine_sound_status_fmt,
                    EngineSynth.profileName(profile), powerKw, (double) speedKmh, (double) rpm);
            lastStatus = text;
            long now = System.currentTimeMillis();
            if (text.equals(lastNotifyText) || now - lastNotifyAt < NOTIFY_MS) return;
            lastNotifyAt = now;
            lastNotifyText = text;
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NotificationHelper.ID_ENGINE,
                        NotificationHelper.engineSound(this, text));
            }
        } catch (Throwable t) {
            LogStore.add(this, "engine sound notification failed: " + t);
        }
    }

    private void audioLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
        }
        short[] buf = new short[FRAMES];
        AudioTrack track = null;
        float curVol = 0f;
        while (active) {
            if (track == null) {
                track = createTrack();
                if (track == null) {
                    sleepQuiet(300L);
                    continue;
                }
                try {
                    track.play();
                } catch (Throwable t) {
                    LogStore.add(this, "engine sound play failed: " + t);
                    releaseTrack(track);
                    track = null;
                    sleepQuiet(300L);
                    continue;
                }
            }
            synth.render(buf, buf.length);
            float target = volumeGain(volume);
            curVol += (target - curVol) * 0.10f;
            if (Math.abs(target - curVol) < 0.0005f) curVol = target;
            try {
                track.setVolume(curVol);
            } catch (Throwable ignored) {
            }
            int off = 0;
            boolean bad = false;
            while (off < buf.length && active) {
                int n;
                try {
                    n = track.write(buf, off, buf.length - off, AudioTrack.WRITE_BLOCKING);
                } catch (Throwable t) {
                    n = -1;
                }
                if (n <= 0) {
                    bad = true;
                    break;
                }
                off += n;
            }
            if (bad) {
                LogStore.add(this, "engine sound: audio write failed, recreating track");
                releaseTrack(track);
                track = null;
                sleepQuiet(150L);
            }
        }
        if (track != null) {
            // Плавное затухание, чтобы не было щелчка.
            for (int i = 0; i < 14 && curVol > 0.002f; i++) {
                curVol *= 0.72f;
                try {
                    track.setVolume(curVol);
                    synth.render(buf, buf.length);
                    track.write(buf, 0, buf.length, AudioTrack.WRITE_BLOCKING);
                } catch (Throwable ignored) {
                    break;
                }
            }
            releaseTrack(track);
        }
    }

    private AudioTrack createTrack() {
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(EngineSynth.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            int min = AudioTrack.getMinBufferSize(EngineSynth.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bytes = Math.max(min > 0 ? min : 0, FRAMES * 2 * 6);
            AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                LogStore.add(this, "engine sound: AudioTrack init failed, state="
                        + track.getState());
                releaseTrack(track);
                return null;
            }
            LogStore.add(this, "engine sound: AudioTrack ready, min=" + min + " buf=" + bytes);
            return track;
        } catch (Throwable t) {
            LogStore.add(this, "engine sound: AudioTrack create failed: " + t);
            return null;
        }
    }

    private static void releaseTrack(AudioTrack track) {
        if (track == null) return;
        try {
            if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) track.pause();
            track.flush();
        } catch (Throwable ignored) {
        }
        try {
            track.release();
        } catch (Throwable ignored) {
        }
    }

    private static float volumeGain(int level) {
        float l = Math.max(0, Math.min(100, level)) / 100f;
        // 50 % -> ~0.30, 100 % -> 0.90 (линейное управление громкостью AudioTrack).
        return 0.9f * (float) Math.pow(l, 1.6);
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void onDestroy() {
        active = false;
        running = false;
        HandlerThread ct = controlThread;
        controlThread = null;
        if (ct != null) {
            try {
                ct.quitSafely();
            } catch (Throwable ignored) {
            }
        }
        control = null;
        Thread at = audioThread;
        audioThread = null;
        if (at != null) {
            try {
                at.join(400L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastStatus = "";
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NotificationHelper.ID_ENGINE);
        } catch (Throwable ignored) {
        }
        stopForeground(true);
        LogStore.add(this, "engine sound: service destroyed");
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
