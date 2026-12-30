/*
 * JNI bridge to tinyasr (https://github.com/dkaraush/tinyasr, GPL-3.0-or-later).
 * Built as libtinyasr.so (static tinyasr + this shim) for arm64-v8a.
 */
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "tinyasr.h"

static void throw_runtime(JNIEnv *env, const char *msg) {
    jclass cls = (*env)->FindClass(env, "java/lang/RuntimeException");
    if (cls != NULL) (*env)->ThrowNew(env, cls, msg != NULL ? msg : "tinyasr error");
}

JNIEXPORT jstring JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeVersion(JNIEnv *env, jclass cls) {
    char buf[32];
    snprintf(buf, sizeof buf, "%u", (unsigned) tinyasr_version());
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jint JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativePinBigCores(JNIEnv *env, jclass cls) {
    int cap[CPU_SETSIZE];
    int n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[96];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    if (n == 0 || max <= 0) return 0;
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++) {
        if (cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    if (big <= 0) return 0;
    if (sched_setaffinity(0, sizeof set, &set) != 0) return 0;
    return big;
}

JNIEXPORT jlong JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeLoadModels(JNIEnv *env, jclass cls,
                                                                            jstring asrPath, jstring vadPath) {
    if (asrPath == NULL || vadPath == NULL) {
        throw_runtime(env, "model path is null");
        return 0;
    }
    const char *asr = (*env)->GetStringUTFChars(env, asrPath, NULL);
    const char *vad = (*env)->GetStringUTFChars(env, vadPath, NULL);
    char err[512];
    err[0] = 0;
    tinyasr_models *m = (asr != NULL && vad != NULL)
            ? tinyasr_load_file(asr, vad, err, sizeof err) : NULL;
    if (asr != NULL) (*env)->ReleaseStringUTFChars(env, asrPath, asr);
    if (vad != NULL) (*env)->ReleaseStringUTFChars(env, vadPath, vad);
    if (m == NULL) {
        throw_runtime(env, err[0] ? err : "tinyasr_load_file failed");
        return 0;
    }
    return (jlong) (intptr_t) m;
}

JNIEXPORT jint JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeChunkMs(JNIEnv *env, jclass cls, jlong models) {
    tinyasr_models *m = (tinyasr_models *) (intptr_t) models;
    return m != NULL ? (jint) tinyasr_chunk_ms(m) : 0;
}

JNIEXPORT void JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeSetThreads(JNIEnv *env, jclass cls,
                                                                           jlong models, jint threads) {
    tinyasr_models *m = (tinyasr_models *) (intptr_t) models;
    if (m != NULL) tinyasr_set_threads(m, threads > 0 ? (uint32_t) threads : 0);
}

JNIEXPORT void JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeFreeModels(JNIEnv *env, jclass cls, jlong models) {
    tinyasr_models *m = (tinyasr_models *) (intptr_t) models;
    if (m != NULL) tinyasr_free(m);
}

JNIEXPORT jlong JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeCreateSession(JNIEnv *env, jclass cls,
                                                                               jlong models, jstring lang,
                                                                               jint beam, jboolean lowCpu) {
    tinyasr_models *m = (tinyasr_models *) (intptr_t) models;
    if (m == NULL) {
        throw_runtime(env, "models not loaded");
        return 0;
    }
    if (lang == NULL) {
        throw_runtime(env, "language is null");
        return 0;
    }
    const char *langUtf = (*env)->GetStringUTFChars(env, lang, NULL);
    char err[512];
    err[0] = 0;
    tinyasr_session *s = langUtf != NULL
            ? tinyasr_session_new(m, langUtf, NULL, beam > 0 ? (uint32_t) beam : 0,
                                  lowCpu ? 1 : 0, err, sizeof err)
            : NULL;
    if (langUtf != NULL) (*env)->ReleaseStringUTFChars(env, lang, langUtf);
    if (s == NULL) {
        throw_runtime(env, err[0] ? err : "tinyasr_session_new failed");
        return 0;
    }
    return (jlong) (intptr_t) s;
}

JNIEXPORT void JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeSetContext(JNIEnv *env, jclass cls,
                                                                          jlong session, jstring title,
                                                                          jstring description, jstring caption,
                                                                          jfloat score) {
    tinyasr_session *s = (tinyasr_session *) (intptr_t) session;
    if (s == NULL) return;
    const char *t = NULL, *d = NULL, *c = NULL;
    if (title != NULL) t = (*env)->GetStringUTFChars(env, title, NULL);
    if (description != NULL) d = (*env)->GetStringUTFChars(env, description, NULL);
    if (caption != NULL) c = (*env)->GetStringUTFChars(env, caption, NULL);
    tinyasr_session_set_context(s, t, d, c, score);
    if (t != NULL) (*env)->ReleaseStringUTFChars(env, title, t);
    if (d != NULL) (*env)->ReleaseStringUTFChars(env, description, d);
    if (c != NULL) (*env)->ReleaseStringUTFChars(env, caption, c);
}

JNIEXPORT jstring JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativePush(JNIEnv *env, jclass cls,
                                                                       jlong session, jfloatArray pcm,
                                                                       jint len) {
    tinyasr_session *s = (tinyasr_session *) (intptr_t) session;
    if (s == NULL || pcm == NULL) return NULL;
    jsize arrLen = (*env)->GetArrayLength(env, pcm);
    if (len <= 0 || len > arrLen) len = arrLen;
    if (len <= 0) return NULL;
    jfloat *ptr = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (ptr == NULL) return NULL;
    const char *res = tinyasr_session_push(s, ptr, (size_t) len);
    (*env)->ReleaseFloatArrayElements(env, pcm, ptr, JNI_ABORT);
    return res != NULL ? (*env)->NewStringUTF(env, res) : NULL;
}

JNIEXPORT jstring JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeFinish(JNIEnv *env, jclass cls, jlong session) {
    tinyasr_session *s = (tinyasr_session *) (intptr_t) session;
    if (s == NULL) return NULL;
    const char *res = tinyasr_session_finish(s);
    return res != NULL ? (*env)->NewStringUTF(env, res) : NULL;
}

JNIEXPORT void JNICALL Java_com_ex2tools_iv_voice_TinyAsr_nativeFreeSession(JNIEnv *env, jclass cls, jlong session) {
    tinyasr_session *s = (tinyasr_session *) (intptr_t) session;
    if (s != NULL) tinyasr_session_free(s);
}
