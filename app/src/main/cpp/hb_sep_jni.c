#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "hb_sep.h"

#define FN(n) Java_nz_hearbeam_app_speaker_SeparatorNative_##n

static void throw_ise(JNIEnv *e, const char *msg) {
    jclass c = (*e)->FindClass(e, "java/lang/IllegalStateException");
    if (c) (*e)->ThrowNew(e, c, msg);
}

JNIEXPORT jlong JNICALL FN(nativeCreate)(JNIEnv *e, jclass c, jbyteArray model, jint threads) {
    (void)c;
    jsize len = (*e)->GetArrayLength(e, model);
    jbyte *bytes = (*e)->GetByteArrayElements(e, model, NULL);
    char err[512] = {0};
    HbSep *s = hb_sep_create(bytes, (size_t)len, threads, err, sizeof err);
    (*e)->ReleaseByteArrayElements(e, model, bytes, JNI_ABORT);
    if (!s) { throw_ise(e, err[0] ? err : "Could not load separation model"); return 0; }
    return (jlong)(intptr_t)s;
}

JNIEXPORT void JNICALL FN(nativeRun)(JNIEnv *e, jclass c, jlong h, jfloatArray mix, jint T, jfloatArray out) {
    (void)c;
    float *x = (*e)->GetFloatArrayElements(e, mix, NULL);
    float *y = (*e)->GetFloatArrayElements(e, out, NULL);
    char err[512] = {0};
    int rc = hb_sep_run((HbSep *)(intptr_t)h, x, T, y, err, sizeof err);
    (*e)->ReleaseFloatArrayElements(e, mix, x, JNI_ABORT);
    (*e)->ReleaseFloatArrayElements(e, out, y, 0);
    if (rc) throw_ise(e, err[0] ? err : "Separation failed");
}

JNIEXPORT void JNICALL FN(nativeFree)(JNIEnv *e, jclass c, jlong h) {
    (void)e; (void)c;
    hb_sep_free((HbSep *)(intptr_t)h);
}
