package com.ex2tools.iv.voice;

/**
 * JNI wrapper for tinyasr (Rust, GPL-3.0-or-later). See tools/tinyasr-jni.
 * All heavy calls block the caller; use only from the dedicated voice thread.
 */
public final class TinyAsr {

    static {
        System.loadLibrary("tinyasr");
    }

    private TinyAsr() {
    }

    public static native String nativeVersion();

    /** Pins current thread to the fastest CPU cluster; returns number of pinned cores (0 if unknown). */
    public static native int nativePinBigCores();

    /** Loads .tzf + silero_vad.onnx; returns models handle or throws RuntimeException. */
    public static native long nativeLoadModels(String asrPath, String vadPath);

    /** @return recommended PCM chunk size in ms, or 0. */
    public static native int nativeChunkMs(long models);

    public static native void nativeSetThreads(long models, int threads);

    public static native void nativeFreeModels(long models);

    /** Creates live streaming session for one language ("ru"). beam <= 0 — default (4). */
    public static native long nativeCreateSession(long models, String lang, int beam, boolean lowCpu);

    /** Context biasing (title has highest priority); pass null to clear. */
    public static native void nativeSetContext(long session, String title, String description,
                                               String caption, float score);

    /** PCM: mono float 16 kHz in [-1, 1] (first len samples). Returns JSON events array or null. */
    public static native String nativePush(long session, float[] pcm, int len);

    /** Finishes the session; returns remaining JSON events or null. */
    public static native String nativeFinish(long session);

    public static native void nativeFreeSession(long session);
}
