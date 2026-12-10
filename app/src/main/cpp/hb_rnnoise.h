/* HearBeam RNNoise streaming wrapper (shared by JNI and host tests). */
#ifndef HB_RNNOISE_H
#define HB_RNNOISE_H
#ifdef __cplusplus
extern "C" {
#endif
typedef struct HbRnnoise HbRnnoise;
HbRnnoise *hb_rn_create(void);
void hb_rn_free(HbRnnoise *s);
int hb_rn_frame_size(void);
/* Output latency in samples relative to input. */
int hb_rn_delay(void);
/* Strength 0..1: 1 = full RNNoise output, 0 = original. Applied as a gain floor
 * per frame so background is reduced by at most (1-strength) mix. */
void hb_rn_set_strength(HbRnnoise *s, float strength);
/* in/out are float samples in [-1,1], len must be multiple of frame size.
 * Returns mean voice-activity probability of processed frames. */
float hb_rn_process(HbRnnoise *s, const float *in, float *out, int len);
#ifdef __cplusplus
}
#endif
#endif
