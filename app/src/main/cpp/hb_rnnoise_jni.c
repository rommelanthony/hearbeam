#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "hb_rnnoise.h"

#define FN(n) Java_nz_hearbeam_app_audio_RnnoiseNative_##n

JNIEXPORT jlong JNICALL FN(nativeCreate)(JNIEnv *e, jclass c) {
    (void)e; (void)c;
    return (jlong)(intptr_t)hb_rn_create();
}
JNIEXPORT jint JNICALL FN(nativeFrameSize)(JNIEnv *e, jclass c) { (void)e; (void)c; return hb_rn_frame_size(); }
JNIEXPORT jint JNICALL FN(nativeDelay)(JNIEnv *e, jclass c) { (void)e; (void)c; return hb_rn_delay(); }
JNIEXPORT void JNICALL FN(nativeSetStrength)(JNIEnv *e, jclass c, jlong h, jfloat k) {
    (void)e; (void)c;
    hb_rn_set_strength((HbRnnoise *)(intptr_t)h, k);
}
JNIEXPORT jfloat JNICALL FN(nativeProcess)(JNIEnv *e, jclass c, jlong h, jfloatArray in, jfloatArray out, jint len) {
    (void)c;
    float *x = (*e)->GetFloatArrayElements(e, in, NULL);
    float *y = (*e)->GetFloatArrayElements(e, out, NULL);
    float vad = hb_rn_process((HbRnnoise *)(intptr_t)h, x, y, len);
    (*e)->ReleaseFloatArrayElements(e, in, x, JNI_ABORT);
    (*e)->ReleaseFloatArrayElements(e, out, y, 0);
    return vad;
}
JNIEXPORT void JNICALL FN(nativeFree)(JNIEnv *e, jclass c, jlong h) {
    (void)e; (void)c;
    hb_rn_free((HbRnnoise *)(intptr_t)h);
}
