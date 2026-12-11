#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "hb_sep.h"
#include "ort/onnxruntime_c_api.h"

struct HbSep {
    const OrtApi *api;
    OrtEnv *env;
    OrtSession *session;
    OrtMemoryInfo *mem;
};

static int fail(const OrtApi *api, OrtStatus *st, char *err, size_t n) {
    if (!st) return 0;
    if (err && n) snprintf(err, n, "%s", api->GetErrorMessage(st));
    api->ReleaseStatus(st);
    return -1;
}

HbSep *hb_sep_create(const void *model, size_t len, int threads, char *err, size_t n) {
    const OrtApiBase *base = OrtGetApiBase();
    const OrtApi *api = base->GetApi(ORT_API_VERSION);
    if (!api) {
        /* Older runtime: fall back to the highest version it serves. */
        for (int v = ORT_API_VERSION - 1; v >= 16 && !api; v--) api = base->GetApi(v);
    }
    if (!api) { if (n) snprintf(err, n, "ONNX Runtime API unavailable"); return NULL; }
    HbSep *s = calloc(1, sizeof(*s));
    s->api = api;
    OrtSessionOptions *opt = NULL;
    if (fail(api, api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "hearbeam", &s->env), err, n)) goto bad;
    if (fail(api, api->CreateSessionOptions(&opt), err, n)) goto bad;
    api->SetIntraOpNumThreads(opt, threads > 0 ? threads : 2);
    api->SetSessionGraphOptimizationLevel(opt, ORT_ENABLE_ALL);
    if (fail(api, api->CreateSessionFromArray(s->env, model, len, opt, &s->session), err, n)) goto bad;
    api->ReleaseSessionOptions(opt); opt = NULL;
    if (fail(api, api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &s->mem), err, n)) goto bad;
    return s;
bad:
    if (opt) api->ReleaseSessionOptions(opt);
    hb_sep_free(s);
    return NULL;
}

int hb_sep_run(HbSep *s, const float *mix, int T, float *out, char *err, size_t n) {
    const OrtApi *api = s->api;
    int64_t shape[2] = {1, T};
    OrtValue *in = NULL, *res = NULL;
    int rc = -1;
    if (fail(api, api->CreateTensorWithDataAsOrtValue(s->mem, (void *)mix, sizeof(float) * (size_t)T,
                                                      shape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &in), err, n))
        return -1;
    const char *in_names[] = {"mix"};
    const char *out_names[] = {"sources"};
    if (fail(api, api->Run(s->session, NULL, in_names, (const OrtValue *const *)&in, 1, out_names, 1, &res), err, n))
        goto done;
    OrtTensorTypeAndShapeInfo *info = NULL;
    if (fail(api, api->GetTensorTypeAndShape(res, &info), err, n)) goto done;
    size_t count = 0;
    api->GetTensorShapeElementCount(info, &count);
    api->ReleaseTensorTypeAndShapeInfo(info);
    float *data = NULL;
    if (fail(api, api->GetTensorMutableData(res, (void **)&data), err, n)) goto done;
    size_t want = (size_t)T * 2;
    memset(out, 0, want * sizeof(float));
    memcpy(out, data, (count < want ? count : want) * sizeof(float));
    rc = 0;
done:
    if (in) api->ReleaseValue(in);
    if (res) api->ReleaseValue(res);
    return rc;
}

void hb_sep_free(HbSep *s) {
    if (!s) return;
    if (s->mem) s->api->ReleaseMemoryInfo(s->mem);
    if (s->session) s->api->ReleaseSession(s->session);
    if (s->env) s->api->ReleaseEnv(s->env);
    free(s);
}
