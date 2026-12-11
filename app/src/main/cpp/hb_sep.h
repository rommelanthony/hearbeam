/* HearBeam speech separation: runs the 2-speaker SepFormer (8 kHz) ONNX model
 * through the ONNX Runtime C API (the same libonnxruntime.so that sherpa-onnx uses). */
#ifndef HB_SEP_H
#define HB_SEP_H
#include <stddef.h>
#ifdef __cplusplus
extern "C" {
#endif
typedef struct HbSep HbSep;
/* On failure returns NULL and writes a message into err (if err_len > 0). */
HbSep *hb_sep_create(const void *model, size_t model_len, int threads, char *err, size_t err_len);
/* mix: T samples at 8 kHz (T must be a multiple of 8). out: T*2 floats, interleaved [t][source].
 * Returns 0 on success, otherwise writes err. */
int hb_sep_run(HbSep *s, const float *mix, int T, float *out, char *err, size_t err_len);
void hb_sep_free(HbSep *s);
#ifdef __cplusplus
}
#endif
#endif
