/*
 * Minimal tinyasr test runner for Android (arm64-v8a).
 * Usage: tinyasr-cli <model.tzf> <silero_vad.onnx> <audio.wav|raw.pcm> [context]
 * Prints JSON events from tinyasr_session_push/finish and prints "TEXT: ..." lines.
 */
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <time.h>

#include "tinyasr.h"

static double now_s(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double) ts.tv_sec + ts.tv_nsec / 1e9;
}

/* Extracts "text" fields from all words arrays in a JSON events string (very small parser). */
static void print_texts(const char *json) {
    if (json == NULL) return;
    printf("%s\n", json);
}

int main(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "usage: %s model.tzf silero_vad.onnx audio.wav|raw.pcm [context]\n", argv[0]);
        return 2;
    }
    char err[512];
    err[0] = 0;
    double t0 = now_s();
    tinyasr_models *m = tinyasr_load_file(argv[1], argv[2], err, sizeof err);
    double t1 = now_s();
    if (m == NULL) {
        fprintf(stderr, "load failed: %s\n", err);
        return 3;
    }
    printf("loaded in %.2fs, chunk_ms=%u, version=%u, langs:", t1 - t0,
           (unsigned) tinyasr_chunk_ms(m), (unsigned) tinyasr_version());
    for (uint32_t i = 0; i < tinyasr_lang_count(m); i++) printf(" %s", tinyasr_lang(m, i));
    printf("\n");
    fflush(stdout);

    tinyasr_session *s = tinyasr_session_new(m, "ru", NULL, 4, 0, err, sizeof err);
    if (s == NULL) {
        fprintf(stderr, "session failed: %s\n", err);
        return 4;
    }
    if (argc > 4) {
        tinyasr_session_set_context(s, argv[4], NULL, NULL, 1.5f);
    }
    FILE *f = fopen(argv[3], "rb");
    if (f == NULL) {
        fprintf(stderr, "cannot open %s\n", argv[3]);
        return 5;
    }
    uint8_t head[44];
    size_t hn = fread(head, 1, sizeof head, f);
    int wav = hn >= 12 && memcmp(head, "RIFF", 4) == 0;
    if (wav) {
        size_t data_pos = 12;
        /* find "data" chunk */
        fseek(f, 12, SEEK_SET);
        uint8_t ch[8];
        while (fread(ch, 1, 8, f) == 8) {
            if (memcmp(ch, "data", 4) == 0) {
                data_pos = (size_t) ftell(f);
                break;
            }
            uint32_t sz = (uint32_t) ch[4] | ((uint32_t) ch[5] << 8)
                    | ((uint32_t) ch[6] << 16) | ((uint32_t) ch[7] << 24);
            fseek(f, (long) sz, SEEK_CUR);
        }
        fseek(f, (long) data_pos, SEEK_SET);
        printf("wav input, data at %zu\n", data_pos);
    } else {
        fseek(f, 0, SEEK_SET);
    }

    const size_t CHUNK = 3200; /* 200 ms at 16 kHz */
    int16_t pcm[CHUNK];
    float fl[CHUNK];
    size_t total = 0;
    double tstart = now_s();
    for (;;) {
        size_t n = fread(pcm, sizeof(int16_t), CHUNK, f);
        if (n == 0) break;
        for (size_t i = 0; i < n; i++) fl[i] = pcm[i] / 32768.0f;
        const char *ev = tinyasr_session_push(s, fl, n);
        if (ev != NULL) print_texts(ev);
        total += n;
    }
    const char *fin = tinyasr_session_finish(s);
    if (fin != NULL) print_texts(fin);
    double tend = now_s();
    printf("DONE audio=%.2fs elapsed=%.2fs speed=%.1fx\n",
           total / 16000.0, tend - tstart, (total / 16000.0) / (tend - tstart + 1e-9));
    tinyasr_session_free(s);
    tinyasr_free(m);
    fclose(f);
    return 0;
}
