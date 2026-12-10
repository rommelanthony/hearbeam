#include <stdlib.h>
#include <string.h>
#include "hb_rnnoise.h"
#include "rnnoise.h"

struct HbRnnoise {
    DenoiseState *st;
    float strength;
    int fs;
    float *dry; /* 2-frame delay line so the dry signal lines up with RNNoise output */
};

int hb_rn_frame_size(void) { return rnnoise_get_frame_size(); }
int hb_rn_delay(void) { return 2 * rnnoise_get_frame_size(); }

HbRnnoise *hb_rn_create(void) {
    HbRnnoise *s = calloc(1, sizeof(*s));
    if (!s) return NULL;
    s->st = rnnoise_create(NULL);
    s->fs = rnnoise_get_frame_size();
    s->dry = calloc((size_t)(2 * s->fs), sizeof(float));
    s->strength = 1.0f;
    if (!s->st || !s->dry) { hb_rn_free(s); return NULL; }
    return s;
}

void hb_rn_free(HbRnnoise *s) {
    if (!s) return;
    if (s->st) rnnoise_destroy(s->st);
    free(s->dry);
    free(s);
}

void hb_rn_set_strength(HbRnnoise *s, float k) {
    s->strength = k < 0 ? 0 : (k > 1 ? 1 : k);
}

float hb_rn_process(HbRnnoise *s, const float *in, float *out, int len) {
    const int fs = s->fs;
    float buf[1024];
    float vad_sum = 0;
    int n = len / fs;
    for (int f = 0; f < n; f++) {
        const float *x = in + f * fs;
        float *y = out + f * fs;
        for (int i = 0; i < fs; i++) buf[i] = x[i] * 32768.0f;
        vad_sum += rnnoise_process_frame(s->st, buf, buf);
        const float k = s->strength;
        for (int i = 0; i < fs; i++) {
            float wet = buf[i] / 32768.0f;
            /* RNNoise output lags input by two frames (measured): mix with delayed dry. */
            y[i] = k * wet + (1.0f - k) * s->dry[i];
        }
        memmove(s->dry, s->dry + fs, (size_t)fs * sizeof(float));
        memcpy(s->dry + fs, x, (size_t)fs * sizeof(float));
    }
    return n ? vad_sum / n : 0;
}
