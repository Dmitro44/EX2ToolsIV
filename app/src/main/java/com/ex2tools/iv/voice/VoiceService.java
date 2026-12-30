package com.ex2tools.iv.voice;

import android.Manifest;
import android.app.Notification;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.scenarios.ScenarioService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Offline voice control on top of tinyasr (streaming + end-of-turn, context biasing).
 * Two modes: WAKE listens for the wake phrase, COMMAND recognizes one utterance and runs it.
 */
public final class VoiceService extends Service {

    public static final String ACTION_TOGGLE = "com.ex2tools.iv.voice.TOGGLE";
    public static final String ACTION_LISTEN = "com.ex2tools.iv.voice.LISTEN";
    public static final String ACTION_SYNC_WAKE = "com.ex2tools.iv.voice.SYNC_WAKE";
    public static final String ACTION_ECARX_KEY = "ecarx.intent.action.ECARX_KEY_RVOICEASSIST_EVENT";

    private static final String EXTRA_ECARX_TYPE = "ecarx.extra.ECARX_KEY_ACTION_TYPE";
    private static final String KEYSERVER_PACKAGE = "com.flyme.auto.keyserver";
    private static final String KEYSERVER_SERVICE = "com.flyme.auto.keyserver.service.AutoKeyService";
    private static final String KEYSERVER_BOOT_ACTION = "com.geely.action.BOOT_KET_SERVICE_APP";

    private static final String ASR_LANG = "ru";
    private static final int SAMPLE_RATE = 16000;
    private static final int MODE_IDLE = 0;
    private static final int MODE_WAKE = 1;
    private static final int MODE_COMMAND = 2;
    private static final long LISTEN_TIMEOUT_MS = 12000L;
    private static final long WAKE_DEBOUNCE_MS = 1500L;
    private static final long TOGGLE_DEBOUNCE_MS = 450L;
    private static final float MAX_SOFT_GAIN = 14.0f;
    private static final double TARGET_RMS = 2800.0d;
    private static final double NOISE_FLOOR_RMS = 60.0d;

    private static volatile boolean running;
    private static volatile boolean ready;
    private static volatile String state = "disabled";
    private static volatile String lastText = "";
    private static volatile long lastKeyserverAt;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger mode = new AtomicInteger(MODE_IDLE);
    private final AtomicBoolean listening = new AtomicBoolean(false);
    private ToneGenerator tones;
    private volatile long lastBeepAt;
    private final AtomicBoolean shouldRecord = new AtomicBoolean(false);
    private final AtomicBoolean restartRecognition = new AtomicBoolean(false);
    private final AtomicBoolean pendingCommand = new AtomicBoolean(false);
    private final StringBuilder pendingFinal = new StringBuilder();

    private volatile long models;
    private volatile AudioRecord audioRecord;
    private volatile Thread recognitionThread;
    private volatile String activeKind;
    private volatile AudioManager audioManager;
    private volatile AudioFocusRequest focusRequest;
    private volatile NoiseSuppressor noiseSuppressor;
    private volatile AutomaticGainControl hardwareAgc;
    private volatile float softAgcGain = 6.0f;
    private volatile String lastPartial = "";
    private volatile VoiceOverlay overlay;

    private long lastKeyAt;
    private long lastToggleAtMs;
    private long lastWakeAtMs;

    private final Runnable timeoutRunnable = this::onTimeout;

    private final BroadcastReceiver keyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION_ECARX_KEY.equals(intent.getAction())) return;
            if (Prefs.steeringClimate(VoiceService.this)
                    && intent.getIntExtra(EXTRA_ECARX_TYPE, 0) == 0) return;
            if (!Prefs.voiceEnabled(VoiceService.this) || !Prefs.voiceMicKey(VoiceService.this)) return;
            int type = intent.getIntExtra(EXTRA_ECARX_TYPE, 0);
            if (type != 0 && type != 1) return;
            long now = System.currentTimeMillis();
            if (now - lastKeyAt < TOGGLE_DEBOUNCE_MS) return;
            lastKeyAt = now;
            LogStore.add(VoiceService.this, "voice key actionType=" + type);
            toggleListening();
        }
    };

    public static boolean isRunning() {
        return running;
    }

    public static boolean isReady() {
        return ready;
    }

    public static String state() {
        return state;
    }

    public static String lastText() {
        return lastText;
    }

    public static void start(Context c) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, VoiceService.class).setAction(ACTION_SYNC_WAKE));
        } catch (Throwable t) {
            LogStore.add(c, "voice start failed: " + t);
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, VoiceService.class));
        } catch (Throwable ignored) {
        }
    }

    public static void listen(Context c) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, VoiceService.class).setAction(ACTION_LISTEN));
        } catch (Throwable t) {
            LogStore.add(c, "voice listen failed: " + t);
        }
    }

    public static void commandsChanged(Context c) {
        if (!Prefs.voiceEnabled(c) || !running) return;
        try {
            ContextCompat.startForegroundService(c, new Intent(c, VoiceService.class)
                    .setAction("com.ex2tools.iv.voice.RELOAD_COMMANDS"));
        } catch (Throwable t) { LogStore.add(c, "voice reload commands: " + t); }
    }

    public static void sync(Context c) {
        if (!Prefs.voiceEnabled(c)) {
            stop(c);
            return;
        }
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, VoiceService.class).setAction(ACTION_SYNC_WAKE));
        } catch (Throwable t) {
            LogStore.add(c, "voice sync failed: " + t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        overlay = new VoiceOverlay(this);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        try {
            tones = new ToneGenerator(AudioManager.STREAM_MUSIC, 70);
        } catch (Throwable ignored) {
        }
        running = true;
        startForegroundSafe();
        registerKeyReceiver();
        maybeStartKeyserver();
        loadModel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Prefs.voiceEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundSafe();
        maybeStartKeyserver();
        String action = intent == null ? null : intent.getAction();
        if ("com.ex2tools.iv.voice.RELOAD_COMMANDS".equals(action)) {
            restartRecognition.set(true);
            return START_STICKY;
        }
        if (ACTION_LISTEN.equals(action)) {
            if (ready) {
                enterCommandMode(null);
            } else {
                pendingCommand.set(true);
            }
        } else if (ACTION_TOGGLE.equals(action)) {
            toggleListening();
        } else {
            syncWakeListening();
        }
        return START_STICKY;
    }

    private void toggleListening() {
        long now = System.currentTimeMillis();
        if (now - lastToggleAtMs < TOGGLE_DEBOUNCE_MS) return;
        lastToggleAtMs = now;
        if (!Prefs.voiceEnabled(this)) return;
        if (mode.get() == MODE_COMMAND) {
            endCommandSession();
            return;
        }
        if (!ready) {
            pendingCommand.set(true);
            return;
        }
        enterCommandMode(null);
    }

    private void loadModel() {
        state = "unpacking";
        executor.execute(() -> {
            try {
                long t0 = System.currentTimeMillis();
                VoiceModel.ensure(this);
                long t1 = System.currentTimeMillis();
                state = "loading";
                long loaded = TinyAsr.nativeLoadModels(
                        VoiceModel.asrFile(this).getAbsolutePath(),
                        VoiceModel.vadFile(this).getAbsolutePath());
                models = loaded;
                LogStore.add(this, "tinyasr loaded: version=" + TinyAsr.nativeVersion()
                        + " chunkMs=" + TinyAsr.nativeChunkMs(loaded)
                        + " unpackMs=" + (t1 - t0) + " loadMs=" + (System.currentTimeMillis() - t1));
                ready = true;
                state = "ready";
                main.post(() -> {
                    if (pendingCommand.getAndSet(false)) {
                        enterCommandMode(null);
                    } else {
                        syncWakeListening();
                    }
                });
            } catch (Throwable t) {
                ready = false;
                state = "error";
                LogStore.add(this, "voice model failed: " + t);
            }
        });
    }

    private void enterCommandMode(String initial) {
        if (!Prefs.voiceEnabled(this)) return;
        if (!ready || models == 0) {
            pendingCommand.set(true);
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            state = "mic_denied";
            Toast.makeText(this, R.string.voice_permission_mic, Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        mode.set(MODE_COMMAND);
        pendingFinal.setLength(0);
        lastPartial = "";
        state = "command";
        LogStore.add(this, "voice command mode");
        if (overlay != null) {
            overlay.show();
            overlay.setTitle(getString(R.string.voice_listening));
            overlay.setText(getString(R.string.voice_command_hint));
        }
        beep(ToneGenerator.TONE_PROP_BEEP, 80);
        requestAudioFocus(true);
        resetTimeout();
        requestRecognizerRestartIfNeeded("command");
        ensureRecognitionRunning();
        if (initial != null && !initial.trim().isEmpty()) {
            handleCommandFinal(initial.trim());
        }
    }

    private void beep(int tone, int durationMs) {
        long now = System.currentTimeMillis();
        if (now - lastBeepAt < 300L) return;
        lastBeepAt = now;
        try {
            if (tones != null) tones.startTone(tone, durationMs);
        } catch (Throwable ignored) {
        }
    }

    private void enterWakeMode() {
        if (!Prefs.voiceEnabled(this) || !Prefs.voiceWake(this) || !ready || models == 0) {
            stopRecognition();
            return;
        }
        mode.set(MODE_WAKE);
        state = "wake";
        if (overlay != null) overlay.hide();
        main.removeCallbacks(timeoutRunnable);
        abandonAudioFocus();
        requestRecognizerRestartIfNeeded("wake");
        ensureRecognitionRunning();
    }

    private void syncWakeListening() {
        if (!Prefs.voiceEnabled(this)) {
            stopRecognition();
            return;
        }
        if (ready && Prefs.voiceWake(this)) {
            if (mode.get() != MODE_COMMAND) enterWakeMode();
        } else if (mode.get() != MODE_COMMAND) {
            stopRecognition();
        }
    }

    private void stopRecognition() {
        main.removeCallbacks(timeoutRunnable);
        shouldRecord.set(false);
        restartRecognition.set(false);
        mode.set(MODE_IDLE);
        pendingFinal.setLength(0);
        lastPartial = "";
        VoiceCalls.clearPending();
        if (overlay != null) overlay.hide();
        abandonAudioFocus();
        state = ready ? "ready" : "disabled";
    }

    private void endCommandSession() {
        main.removeCallbacks(timeoutRunnable);
        pendingFinal.setLength(0);
        lastPartial = "";
        VoiceCalls.clearPending();
        if (overlay != null) overlay.hide();
        if (Prefs.voiceEnabled(this) && Prefs.voiceWake(this) && ready) {
            enterWakeMode();
        } else {
            stopRecognition();
        }
    }

    private void requestRecognizerRestartIfNeeded(String kind) {
        if (!listening.get()) return;
        if (!kind.equals(activeKind) || restartRecognition.get()) {
            LogStore.add(this, "restart recognizer " + activeKind + " -> " + kind);
            restartRecognition.set(true);
            shouldRecord.set(false);
        }
    }

    private void ensureRecognitionRunning() {
        if (listening.get() || models == 0 || mode.get() == MODE_IDLE) return;
        listening.set(true);
        shouldRecord.set(true);
        restartRecognition.set(false);
        String kind = mode.get() == MODE_WAKE ? "wake" : "command";
        activeKind = kind;
        long localModels = models;
        Thread thread = new Thread(() -> recognitionLoop(localModels, kind), "voice-asr");
        recognitionThread = thread;
        thread.start();
    }

    private void afterRecognitionStopped() {
        if (!running || mode.get() == MODE_IDLE || !ready || models == 0) return;
        shouldRecord.set(true);
        ensureRecognitionRunning();
    }

    private void recognitionLoop(long localModels, String kind) {
        AudioRecord record = null;
        long session = 0;
        boolean failed = false;
        boolean sessionFinished = false;
        boolean isWake = "wake".equals(kind);
        AsrText acc = new AsrText();
        try {
            record = createAudioRecord();
            if (record == null) {
                main.post(() -> {
                    Toast.makeText(this, R.string.voice_permission_mic, Toast.LENGTH_LONG).show();
                    stopRecognition();
                });
                return;
            }
            audioRecord = record;
            int big = 0;
            try {
                big = TinyAsr.nativePinBigCores();
            } catch (Throwable ignored) {
            }
            try {
                TinyAsr.nativeSetThreads(localModels, big > 0 ? big : 1);
            } catch (Throwable ignored) {
            }
            if (big <= 0) big = 1;
            session = TinyAsr.nativeCreateSession(localModels, ASR_LANG, 4, isWake);
            if (session == 0) throw new IllegalStateException("tinyasr session not created");
            applyBias(session, kind);
            record.startRecording();
            attachAudioEffects(record);
            softAgcGain = isWake ? 4.0f : 6.0f;

            int min = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int frame = min > 0 ? (min * 2) / 2 : 2048;
            if (frame < 2048) frame = 2048;
            short[] pcm = new short[frame];
            float[] fbuf = new float[frame];
            int skip = isWake ? 0 : 4000;

            while (shouldRecord.get() && !restartRecognition.get() && mode.get() != MODE_IDLE) {
                int read;
                try {
                    read = record.read(pcm, 0, frame);
                } catch (Throwable t) {
                    break;
                }
                if (read < 0) {
                    if (shouldRecord.get()) failed = true;
                    break;
                }
                if (read == 0) {
                    try {
                        Thread.sleep(10L);
                    } catch (InterruptedException ignored) {
                    }
                    continue;
                }
                if (skip > 0) {
                    skip -= read;
                    continue;
                }
                applySoftAgc(pcm, read);
                for (int i = 0; i < read; i++) fbuf[i] = pcm[i] / 32768.0f;
                String json;
                try {
                    json = TinyAsr.nativePush(session, fbuf, read);
                } catch (Throwable t) {
                    LogStore.add(this, "voice push failed: " + t);
                    break;
                }
                if (json == null || json.isEmpty()) continue;
                Events ev = applyEvents(json, acc);
                if (isWake) {
                    String full = acc.full();
                    if (!full.isEmpty() && VoiceCommands.isWakeText(full)) {
                        LogStore.add(this, "voice wake: " + full);
                        main.post(this::onWakeDetected);
                        shouldRecord.set(false);
                        break;
                    }
                    if (ev.eou) {
                        // Sentence ended: run the full-context pass and check its final text too.
                        String fin = null;
                        try {
                            fin = TinyAsr.nativeFinish(session);
                        } catch (Throwable ignored) {
                        }
                        sessionFinished = true;
                        if (fin != null && !fin.isEmpty()) applyEvents(fin, acc);
                        String finalText = acc.full();
                        if (!finalText.isEmpty() && VoiceCommands.isWakeText(finalText)) {
                            LogStore.add(this, "voice wake final: " + finalText);
                            main.post(this::onWakeDetected);
                            shouldRecord.set(false);
                            break;
                        }
                        if (!finalText.isEmpty()) {
                            LogStore.add(this, "voice wake heard: " + finalText);
                        }
                        shouldRecord.set(false);
                        break;
                    }
                } else {
                    if (ev.partialChanged) {
                        String full = acc.full();
                        if (!full.isEmpty()) {
                            final String partial = full;
                            main.post(() -> onPartialText(partial));
                        }
                    }
                    if (ev.eou || acc.lastEou) {
                        acc.lastEou = false;
                        String fin = null;
                        try {
                            fin = TinyAsr.nativeFinish(session);
                        } catch (Throwable ignored) {
                        }
                        sessionFinished = true;
                        if (fin != null && !fin.isEmpty()) applyEvents(fin, acc);
                        String text = acc.finalText();
                        LogStore.add(this, "ASR final: " + text);
                        shouldRecord.set(false);
                        if (!text.trim().isEmpty()) {
                            final String finalText = text.trim();
                            main.post(() -> handleCommandFinal(finalText));
                        }
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            failed = true;
            LogStore.add(this, "voice recognition failed: " + t);
            main.post(() -> state = "error");
        } finally {
            releaseAudioEffects();
            if (record != null) {
                try {
                    record.stop();
                } catch (Throwable ignored) {
                }
                try {
                    record.release();
                } catch (Throwable ignored) {
                }
            }
            audioRecord = null;
            if (session != 0) {
                try {
                    TinyAsr.nativeFreeSession(session);
                } catch (Throwable ignored) {
                }
            }
            listening.set(false);
            activeKind = null;
            if (failed) {
                main.post(this::stopRecognition);
            } else {
                main.post(this::afterRecognitionStopped);
            }
        }
    }

    private void applyBias(long session, String kind) {
        try {
            String[] bias = VoiceGrammar.bias(this, kind);
            TinyAsr.nativeSetContext(session, bias[0], bias[1], bias[2], 1.5f);
        } catch (Throwable t) {
            LogStore.add(this, "voice bias failed: " + t);
        }
    }

    private void onWakeDetected() {
        if (mode.get() != MODE_WAKE) return;
        long now = System.currentTimeMillis();
        if (now - lastWakeAtMs < WAKE_DEBOUNCE_MS) return;
        lastWakeAtMs = now;
        enterCommandMode(null);
    }

    private void onPartialText(String text) {
        if (mode.get() != MODE_COMMAND) return;
        if (!running) return;
        lastText = text;
        lastPartial = text;
        if (overlay != null) overlay.setText(overlayText(text));
        resetTimeout();
    }

    private void handleCommandFinal(String text) {
        lastText = text;
        broadcastVoiceText(text);
        if (pendingFinal.length() == 0) {
            VoiceCommands.Result direct = VoiceCommands.execute(this, text);
            if (direct.handled) {
                finishWithReply(direct.reply);
                return;
            }
            if (direct.prompt != null) {
                lastText = direct.prompt;
                lastPartial = "";
                if (overlay != null) overlay.setText(direct.prompt);
                Toast.makeText(getApplicationContext(), direct.prompt, Toast.LENGTH_LONG).show();
                LogStore.add(this, "voice prompt: " + direct.prompt);
                resetTimeout();
                return;
            }
            appendPending(text);
            lastPartial = text;
            if (overlay != null) overlay.setText(lastPartial);
            resetTimeout();
            return;
        }
        appendPending(text);
        String combined = pendingFinal.toString().trim();
        VoiceCommands.Result result = VoiceCommands.execute(this, combined);
        if (result.handled) {
            finishWithReply(result.reply);
            return;
        }
        lastPartial = combined;
        if (overlay != null) overlay.setText(combined);
        resetTimeout();
        if (pendingFinal.length() > 180) {
            pendingFinal.setLength(0);
        }
    }

    private void finishWithReply(String reply) {
        LogStore.add(this, "voice reply: " + reply);
        pendingFinal.setLength(0);
        lastPartial = "";
        if (overlay != null) overlay.setText(reply);
        Toast.makeText(getApplicationContext(), reply, Toast.LENGTH_SHORT).show();
        endCommandSession();
    }

    private void broadcastVoiceText(String text) {
        if (text == null || text.trim().isEmpty()) return;
        try {
            Intent intent = new Intent(ScenarioService.ACTION_VOICE_TEXT)
                    .setPackage(getPackageName())
                    .putExtra(ScenarioService.EXTRA_VOICE_TEXT, text);
            sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }

    private String overlayText(String partial) {
        if (pendingFinal.length() == 0) return partial;
        return pendingFinal.toString().trim() + " " + partial;
    }

    private void appendPending(String text) {
        if (pendingFinal.length() > 0) pendingFinal.append(' ');
        pendingFinal.append(text);
    }

    private void resetTimeout() {
        main.removeCallbacks(timeoutRunnable);
        if (mode.get() == MODE_COMMAND) {
            main.postDelayed(timeoutRunnable, LISTEN_TIMEOUT_MS);
        }
    }

    private void onTimeout() {
        if (mode.get() != MODE_COMMAND) return;
        boolean handled = false;
        String text = pendingFinal.length() > 0 ? pendingFinal.toString().trim() : lastPartial;
        if (lastPartial != null && lastPartial.length() > text.length()) text = lastPartial;
        pendingFinal.setLength(0);
        if (text != null && !text.isEmpty()) {
            broadcastVoiceText(text);
            VoiceCommands.Result result = VoiceCommands.execute(this, text);
            if (result.handled) {
                handled = true;
                LogStore.add(this, "voice reply: " + result.reply);
                Toast.makeText(getApplicationContext(), result.reply, Toast.LENGTH_SHORT).show();
            }
        }
        if (!handled) {
            LogStore.add(this, "voice timeout, no match: " + text);
            Toast.makeText(getApplicationContext(), R.string.voice_no_match, Toast.LENGTH_SHORT).show();
        }
        endCommandSession();
    }

    private void requestAudioFocus(boolean exclusive) {
        AudioManager am = audioManager;
        if (am == null) return;
        abandonAudioFocus();
        try {
            AudioFocusRequest request = new AudioFocusRequest.Builder(
                    exclusive ? AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
                            : AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAcceptsDelayedFocusGain(true)
                    .setWillPauseWhenDucked(false)
                    .build();
            focusRequest = request;
            am.requestAudioFocus(request);
        } catch (Throwable ignored) {
        }
    }

    private void abandonAudioFocus() {
        AudioManager am = audioManager;
        AudioFocusRequest request = focusRequest;
        focusRequest = null;
        if (am == null || request == null) return;
        try {
            am.abandonAudioFocusRequest(request);
        } catch (Throwable ignored) {
        }
    }

    private void startForegroundSafe() {
        try {
            Notification n = NotificationHelper.voice(this);
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NotificationHelper.ID_VOICE, n,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(NotificationHelper.ID_VOICE, n);
            }
        } catch (Throwable t) {
            LogStore.add(this, "voice foreground failed: " + t);
        }
    }

    private void registerKeyReceiver() {
        try {
            IntentFilter filter = new IntentFilter(ACTION_ECARX_KEY);
            filter.setPriority(999);
            filter.addCategory(Intent.CATEGORY_DEFAULT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(keyReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(keyReceiver, filter);
            }
            LogStore.add(this, "voice key receiver registered");
        } catch (Throwable t) {
            LogStore.add(this, "voice key receiver failed: " + t);
        }
    }

    private void unregisterKeyReceiver() {
        try {
            unregisterReceiver(keyReceiver);
        } catch (Throwable ignored) {
        }
    }

    private void maybeStartKeyserver() {
        if (!Prefs.voiceEnabled(this) || !Prefs.voiceMicKey(this)) return;
        long now = System.currentTimeMillis();
        if (now - lastKeyserverAt < 15000L) return;
        lastKeyserverAt = now;
        new Thread(() -> {
            ComponentName component = new ComponentName(KEYSERVER_PACKAGE, KEYSERVER_SERVICE);
            for (int i = 0; i < 2 && running; i++) {
                try {
                    startForegroundService(new Intent().setComponent(component));
                    LogStore.add(this, "keyserver start requested");
                } catch (Throwable t) {
                    LogStore.add(this, "keyserver start failed: " + t);
                    startKeyserverFallback();
                }
                try {
                    Intent boot = new Intent(KEYSERVER_BOOT_ACTION);
                    boot.setPackage(KEYSERVER_PACKAGE);
                    sendBroadcast(boot);
                } catch (Throwable t) {
                    LogStore.add(this, "keyserver broadcast failed: " + t);
                }
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "keyserver-keepalive").start();
    }

    private void startKeyserverFallback() {
        try {
            String cmd = "am start-foreground-service -n " + KEYSERVER_PACKAGE + "/" + KEYSERVER_SERVICE
                    + " 2>/dev/null || am startservice -n " + KEYSERVER_PACKAGE + "/" + KEYSERVER_SERVICE
                    + " 2>/dev/null; am startservice -a " + KEYSERVER_BOOT_ACTION + " 2>/dev/null";
            Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            LogStore.add(this, "keyserver fallback requested");
        } catch (Throwable t) {
            LogStore.add(this, "keyserver fallback failed: " + t);
        }
    }

    private AudioRecord createAudioRecord() {
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) min = 4096;
        int buffer = Math.max(min * 4, min);
        int[] sources = {
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.DEFAULT
        };
        for (int source : sources) {
            AudioRecord record = null;
            try {
                record = new AudioRecord(source, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, buffer);
                if (record.getState() == AudioRecord.STATE_INITIALIZED) {
                    LogStore.add(this, "voice audio source=" + source);
                    return record;
                }
            } catch (Throwable t) {
                LogStore.add(this, "voice audio source " + source + " failed: " + t);
            }
            if (record != null) {
                try {
                    record.release();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private void attachAudioEffects(AudioRecord record) {
        releaseAudioEffects();
        int session = record.getAudioSessionId();
        if (session == 0) return;
        if (NoiseSuppressor.isAvailable()) {
            try {
                noiseSuppressor = NoiseSuppressor.create(session);
                if (noiseSuppressor != null) noiseSuppressor.setEnabled(true);
            } catch (Throwable ignored) {
            }
        }
        if (AutomaticGainControl.isAvailable()) {
            try {
                hardwareAgc = AutomaticGainControl.create(session);
                if (hardwareAgc != null) hardwareAgc.setEnabled(true);
            } catch (Throwable ignored) {
            }
        }
        LogStore.add(this, "voice audiofx ns=" + (noiseSuppressor != null)
                + " agc=" + (hardwareAgc != null));
    }

    private void releaseAudioEffects() {
        if (noiseSuppressor != null) {
            try {
                noiseSuppressor.release();
            } catch (Throwable ignored) {
            }
            noiseSuppressor = null;
        }
        if (hardwareAgc != null) {
            try {
                hardwareAgc.release();
            } catch (Throwable ignored) {
            }
            hardwareAgc = null;
        }
    }

    private double applySoftAgc(short[] data, int len) {
        double sum = 0;
        for (int i = 0; i < len; i++) {
            double v = data[i];
            sum += v * v;
        }
        double rms = Math.sqrt(sum / Math.max(1, len));
        if (rms > NOISE_FLOOR_RMS) {
            softAgcGain = (float) Math.max(1.0, Math.min(MAX_SOFT_GAIN, TARGET_RMS / rms)) * 0.18f
                    + softAgcGain * 0.82f;
        } else {
            softAgcGain = Math.max(2.0f, softAgcGain * 0.98f);
        }
        if (softAgcGain > 1.02f) {
            for (int i = 0; i < len; i++) {
                int v = (int) (data[i] * softAgcGain);
                if (v > 32767) v = 32767;
                else if (v < -32768) v = -32768;
                data[i] = (short) v;
            }
        }
        return rms;
    }

    @Override
    public void onDestroy() {
        running = false;
        ready = false;
        state = "disabled";
        mode.set(MODE_IDLE);
        shouldRecord.set(false);
        restartRecognition.set(false);
        main.removeCallbacks(timeoutRunnable);
        unregisterKeyReceiver();
        if (overlay != null) {
            overlay.destroy();
            overlay = null;
        }
        if (tones != null) {
            try { tones.release(); } catch (Throwable ignored) {}
            tones = null;
        }
        AudioRecord record = audioRecord;
        if (record != null) {
            try {
                record.stop();
            } catch (Throwable ignored) {
            }
        }
        Thread thread = recognitionThread;
        recognitionThread = null;
        if (thread != null) {
            try {
                thread.join(2000L);
            } catch (InterruptedException ignored) {
            }
        }
        releaseAudioEffects();
        abandonAudioFocus();
        executor.shutdownNow();
        long m = models;
        models = 0;
        if (m != 0) {
            try {
                TinyAsr.nativeFreeModels(m);
            } catch (Throwable ignored) {
            }
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------------------------------------------------------------
    // tinyasr event parsing

    private static final class AsrText {
        final StringBuilder committed = new StringBuilder();
        String partial = "";
        boolean lastEou;

        String full() {
            String c = committed.toString();
            if (partial == null || partial.isEmpty()) return c;
            if (c.isEmpty()) return partial;
            return c + " " + partial;
        }

        String finalText() {
            String c = committed.toString().trim();
            if (!c.isEmpty()) return c;
            return partial == null ? "" : partial.trim();
        }
    }

    private static final class Events {
        boolean eou;
        boolean partialChanged;
    }

    private static Events applyEvents(String json, AsrText acc) {
        Events out = new Events();
        String newPartial = null;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject ev = arr.optJSONObject(i);
                if (ev == null) continue;
                String type = ev.optString("type", "");
                switch (type) {
                    case "commit":
                        appendWords(acc.committed, ev.optJSONArray("words"));
                        break;
                    case "replace":
                        acc.committed.setLength(0);
                        appendWords(acc.committed, ev.optJSONArray("words"));
                        break;
                    case "partial": {
                        String open = wordsText(ev.optJSONArray("open"));
                        String tail = wordsText(ev.optJSONArray("tail"));
                        if (open.isEmpty()) newPartial = tail;
                        else if (tail.isEmpty()) newPartial = open;
                        else newPartial = open + " " + tail;
                        break;
                    }
                    case "eou": {
                        if (ev.optDouble("p", 0) > 0.5) {
                            out.eou = true;
                            acc.lastEou = true;
                        }
                        break;
                    }
                    default:
                        break;
                }
            }
        } catch (Throwable ignored) {
            // malformed event JSON — ignore
        }
        if (newPartial != null && !newPartial.equals(acc.partial)) {
            acc.partial = newPartial;
            out.partialChanged = true;
        }
        return out;
    }

    private static void appendWords(StringBuilder sb, JSONArray words) {
        if (words == null) return;
        for (int i = 0; i < words.length(); i++) {
            JSONObject w = words.optJSONObject(i);
            if (w == null) {
                String s = words.optString(i, "");
                if (!s.isEmpty()) {
                    if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') sb.append(' ');
                    sb.append(s);
                }
                continue;
            }
            String t = w.optString("text", "");
            if (t.isEmpty()) continue;
            boolean join = w.optBoolean("join", false);
            if (!join && sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') sb.append(' ');
            sb.append(t);
        }
    }

    private static String wordsText(JSONArray words) {
        StringBuilder sb = new StringBuilder();
        appendWords(sb, words);
        return sb.toString();
    }
}
