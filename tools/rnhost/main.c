/* Host test: rnhost in.wav out.wav [strength]; 48k mono 16-bit wav, 44-byte header assumed */
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <time.h>
#include "hb_rnnoise.h"
int main(int c, char **v) {
    FILE *fi = fopen(v[1], "rb"); fseek(fi, 0, SEEK_END); long sz = ftell(fi); fseek(fi, 0, SEEK_SET);
    unsigned char hdr[44]; fread(hdr, 1, 44, fi);
    long n = (sz - 44) / 2; int16_t *pcm = malloc(n * 2); fread(pcm, 2, n, fi); fclose(fi);
    HbRnnoise *s = hb_rn_create(); int fs = hb_rn_frame_size();
    if (c > 3) hb_rn_set_strength(s, atof(v[3]));
    long tot = ((n + hb_rn_delay()) / fs + 1) * fs;
    float *x = calloc(tot, 4), *y = calloc(tot, 4);
    for (long i = 0; i < n; i++) x[i] = pcm[i] / 32768.0f;
    clock_t t = clock(); float vad = hb_rn_process(s, x, y, (int)tot);
    double el = (double)(clock() - t) / CLOCKS_PER_SEC;
    FILE *fo = fopen(v[2], "wb"); fwrite(hdr, 1, 44, fo);
    for (long i = 0; i < n; i++) { float f = y[i + hb_rn_delay()] * 32767.0f; if (f > 32767) f = 32767; if (f < -32768) f = -32768; int16_t q = (int16_t)f; fwrite(&q, 2, 1, fo); }
    fclose(fo);
    fprintf(stderr, "fs=%d RTF=%.4f vad=%.2f\n", fs, el / (n / 48000.0), vad);
    hb_rn_free(s); return 0;
}
