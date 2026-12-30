package com.ex2tools.iv.engine;

/**
 * Офлайн-синтезатор звука двигателя (без сэмплов, сети и системных патчей).
 *
 * <p>Профили: V8 (cross-plane burble), V12, GT3 (плоская «шестёрка» с высокими
 * оборотами) и Электро (инверторный свист). Вход — мгновенная мощность ВВБ
 * (кВт), скорость (км/ч) и признак стоянки. Синтез — сумма гармоник основной частоты (частота
 * вспышек для ДВС или электрическая частота мотора для EV), мягкое насыщение
 * и низкочастотный шум выхлопа/инвертора. Всё считается на лету в аудио-потоке
 * (48 кГц, моно, 16 бит).</p>
 *
 * <p>Потоки: вход/профиль пишет управляющий поток (volatile-поля), рендер и
 * состояние гармоник принадлежат только аудио-потоку.</p>
 */
public final class EngineSynth {

    public static final int SAMPLE_RATE = 48000;
    public static final int PROFILE_V8 = 0;
    public static final int PROFILE_V12 = 1;
    public static final int PROFILE_GT3 = 2;
    public static final int PROFILE_ELECTRIC = 3;
    public static final int PROFILE_COUNT = 4;

    private static final double TWO_PI = Math.PI * 2.0;
    private static final int MAX_PARTIALS = 14;

    /** «Вспышки» на оборот (4-тактный ДВС: цилиндры/2) или число пар полюсов (EV). */
    private static final float[] RATE = {4f, 6f, 3f, 4f};
    private static final float[] IDLE_RPM = {750f, 700f, 950f, 500f};
    private static final float[] REDLINE_RPM = {6500f, 7800f, 9000f, 12500f};
    /** Верхние передачи, км/ч (последняя — бесконечная). */
    private static final float[][] GEAR_TOPS = {
            {40f, 72f, 105f, 140f, 180f, 1000f},
            {42f, 76f, 112f, 148f, 190f, 1000f},
            {40f, 68f, 98f, 130f, 162f, 1000f},
            {1000f},
    };
    private static final float[] NOISE = {0.085f, 0.055f, 0.07f, 0.016f};
    private static final float[] MASTER = {0.27f, 0.24f, 0.25f, 0.30f};

    /** Гармоники: множитель основной частоты и относительная громкость. */
    private static final float[][] ORDERS = {
            {0.5f, 1f, 1.5f, 2f, 2.5f, 3f, 4f, 5f, 6f, 8f, 10f},
            {0.5f, 1f, 1.5f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 10f, 12f},
            {0.5f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 12f, 14f},
            {0.5f, 1f, 2f, 3f, 4f, 5f, 6f, 8f},
    };
    private static final float[][] GAINS = {
            {0.55f, 1.0f, 0.28f, 0.62f, 0.18f, 0.42f, 0.30f, 0.20f, 0.14f, 0.08f, 0.04f},
            {0.18f, 1.0f, 0.12f, 0.68f, 0.52f, 0.40f, 0.28f, 0.22f, 0.16f, 0.11f, 0.07f, 0.04f},
            {0.22f, 0.85f, 1.0f, 0.90f, 0.78f, 0.66f, 0.56f, 0.46f, 0.38f, 0.30f, 0.24f, 0.16f, 0.10f},
            {0.30f, 0.62f, 0.46f, 0.36f, 0.24f, 0.16f, 0.11f, 0.06f},
    };

    private volatile int wantedProfile = PROFILE_V8;

    // Вход (пишет управляющий поток).
    private volatile float inPowerKw;
    private volatile float inSpeedKmh;
    private volatile boolean inParked = true;

    // Выход для UI (пишет аудио-поток).
    private volatile float outRpm;
    private volatile float outLoad;

    // Состояние синтеза (только аудио-поток).
    private int profile = -1;
    private int partials;
    private float rpm;
    private float load;
    private float t;
    private float noiseLp;
    private int rng = 0x13579BDF;
    private int gear;
    private boolean primed;
    private final float[] phases = new float[MAX_PARTIALS];
    private final float[] effGain = new float[MAX_PARTIALS];
    private final float[] freqPerRpm = new float[MAX_PARTIALS];

    public void setProfile(int p) {
        wantedProfile = Math.max(0, Math.min(PROFILE_COUNT - 1, p));
    }

    public void setInput(float powerKw, float speedKmh, boolean parked) {
        inPowerKw = Float.isFinite(powerKw) ? powerKw : 0f;
        inSpeedKmh = Float.isFinite(speedKmh) ? speedKmh : 0f;
        inParked = parked;
    }

    /** Обороты (ДВС или мотор для EV), последнего отрендеренного буфера. */
    public float rpm() {
        return outRpm;
    }

    public float load() {
        return outLoad;
    }

    public static String profileName(int p) {
        switch (p) {
            case PROFILE_V12:
                return "V12";
            case PROFILE_GT3:
                return "GT3";
            case PROFILE_ELECTRIC:
                return "Электро";
            default:
                return "V8";
        }
    }

    /**
     * Заполняет {@code out[0..frames)} синтезированным звуком. Вызывать только
     * из одного (аудио) потока.
     */
    public void render(short[] out, int frames) {
        if (wantedProfile != profile) applyProfile(wantedProfile);
        float idle = IDLE_RPM[profile];
        float redline = REDLINE_RPM[profile];
        float rate = RATE[profile];
        float speed = Math.abs(inSpeedKmh);
        float power = inPowerKw;

        float loadTarget;
        float rpmTarget;
        if (profile == PROFILE_ELECTRIC) {
            loadTarget = clamp01(Math.abs(power) / 140f) * 0.90f + 0.03f;
            rpmTarget = idle + speed * 78f + loadTarget * 1000f;
        } else {
            loadTarget = inParked ? 0.02f
                    : clamp01(Math.abs(power) / 140f) * 0.92f + 0.03f;
            rpmTarget = iceRpm(speed, idle, redline, loadTarget);
        }
        if (!primed) {
            primed = true;
            load = loadTarget;
            rpm = rpmTarget;
        }

        float tauRpm = profile == PROFILE_ELECTRIC ? 0.10f : 0.13f;
        float aRpm = 1f - (float) Math.exp(-1.0 / (tauRpm * SAMPLE_RATE));
        float aLoad = 1f - (float) Math.exp(-1.0 / (0.08f * SAMPLE_RATE));

        float inv60 = rate / 60f;
        float twoPi = (float) TWO_PI;
        float flutterW = (float) (TWO_PI * 6.3);
        for (int h = 0; h < partials; h++) {
            freqPerRpm[h] = (float) (TWO_PI * (ORDERS[profile][h] * inv60) / SAMPLE_RATE);
        }
        float noiseGain = NOISE[profile];
        float master = MASTER[profile];
        float invSr = 1f / SAMPLE_RATE;

        for (int i = 0; i < frames; i++) {
            load += (loadTarget - load) * aLoad;
            rpm += (rpmTarget - rpm) * aRpm;
            float l = clamp01(load);
            float rNorm = clamp01((rpm - idle) / Math.max(1f, redline - idle));

            // Яркость: на холостых и малой нагрузке верхние гармоники тише.
            float bright = (0.22f + 0.78f * l) * (0.52f + 0.48f * rNorm);
            if ((i & 15) == 0) {
                float f0 = rpm * inv60;
                for (int h = 0; h < partials; h++) {
                    float base = GAINS[profile][h];
                    float g = ORDERS[profile][h] <= 1.5f ? base : base * bright;
                    // Частоты выше ~17 кГц не синтезируем (антиалиасинг).
                    if (ORDERS[profile][h] * f0 > 17000f) g = 0f;
                    effGain[h] = g;
                }
            }
            float sum = 0f;
            for (int h = 0; h < partials; h++) {
                float g = effGain[h];
                if (g == 0f) continue;
                float ph = phases[h] + freqPerRpm[h] * rpm;
                if (ph >= twoPi) ph -= twoPi;
                phases[h] = ph;
                sum += g * (float) Math.sin(ph);
            }
            // Шум выхлопа/инвертора через однополюсный ФНЧ.
            rng = rng * 1664525 + 1013904223;
            float white = (rng >> 8) * (1f / 8388608f);
            noiseLp += (white - noiseLp) * 0.09f;
            float noiseMix = noiseGain * (0.30f + 0.70f * l) * (0.55f + 0.45f * rNorm);

            // Лёгкая «дрожь» на 6.3 Гц, чтобы тон не был механическим.
            t += invSr;
            if (t > 100f) t -= 100f;
            float flutter = 1f + 0.045f * (float) Math.sin(flutterW * t);

            float y = (sum + noiseLp * noiseMix) * flutter;
            // Мягкое ограничение до насыщения.
            y = y / (1f + 0.45f * Math.abs(y));
            float level = master * (0.58f + 0.42f * clamp01(l * 0.9f + rNorm * 0.35f));
            y *= level;
            if (y > 0.97f) y = 0.97f;
            else if (y < -0.97f) y = -0.97f;
            out[i] = (short) (y * 32767f);
        }
        outRpm = rpm;
        outLoad = load;
    }

    private float iceRpm(float speed, float idle, float redline, float loadNow) {
        float[] tops = GEAR_TOPS[profile];
        int g = Math.max(0, Math.min(tops.length - 1, gear));
        while (g < tops.length - 1 && speed >= tops[g]) g++;
        while (g > 0 && speed < tops[g - 1] - 4f) g--;
        gear = g;
        float start = g == 0 ? 0f : tops[g - 1];
        float top = tops[g];
        if (top > 900f) top = start + 80f;
        float frac = clamp01((speed - start) / Math.max(4f, top - start));
        float low = idle + loadNow * 500f;
        float high = redline - loadNow * 250f;
        return Math.max(idle, low + frac * Math.max(100f, high - low));
    }

    private void applyProfile(int p) {
        profile = p;
        partials = Math.min(MAX_PARTIALS, ORDERS[p].length);
        primed = false;
        gear = 0;
        t = 0f;
        noiseLp = 0f;
        for (int i = 0; i < phases.length; i++) phases[i] = 0f;
        outRpm = 0f;
        outLoad = 0f;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
