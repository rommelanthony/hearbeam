"""Reference implementation of HearBeam's speaker-track builder (mirrors SpeakerTracks.kt).

usage: speaker_tracks_ref.py seg.onnx emb.onnx sep.onnx scene.wav scene.json [--no-sep]
Prints per-speaker SI-SDR of the isolated track vs the true source.
"""
import sys, json, itertools, numpy as np, soundfile as sf, sherpa_onnx, onnxruntime as ort
from scipy.signal import resample_poly
seg_m, emb_m, sep_m, wav, gt = sys.argv[1:6]; use_sep = "--no-sep" not in sys.argv
SR = 16000; HOP = 160  # 10 ms frames
FADE = int(0.02 * SR); CTX = int(0.5 * SR); MIN_MARGIN = 0.15

def diarize(x):
    cfg = sherpa_onnx.OfflineSpeakerDiarizationConfig(
        segmentation=sherpa_onnx.OfflineSpeakerSegmentationModelConfig(
            pyannote=sherpa_onnx.OfflineSpeakerSegmentationPyannoteModelConfig(model=seg_m), num_threads=2),
        embedding=sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb_m, num_threads=2),
        clustering=sherpa_onnx.FastClusteringConfig(num_clusters=-1, threshold=0.7),
        min_duration_on=0.3, min_duration_off=0.5)
    return [(r.speaker, r.start, r.end) for r in sherpa_onnx.OfflineSpeakerDiarization(cfg).process(x).sort_by_start_time()]

ext = sherpa_onnx.SpeakerEmbeddingExtractor(sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb_m, num_threads=2))
def embed(x):
    s = ext.create_stream(); s.accept_waveform(SR, x.astype(np.float32)); s.input_finished()
    e = np.array(ext.compute(s)); return e / (np.linalg.norm(e) + 1e-9)

def smooth_mask(active):  # frame bool -> sample gain with fades
    g = np.repeat(active.astype(np.float32), HOP)
    k = np.ones(FADE) / FADE
    return np.convolve(g, k, "same")

x, sr = sf.read(wav, dtype="float32"); assert sr == SR
segs = diarize(x); spk = sorted(set(s for s, _, _ in segs)); nF = len(x) // HOP + 1
A = np.zeros((len(spk), nF), bool)
for s, a, b in segs: A[spk.index(s), int(a * 100):int(b * 100)] = True
n_act = A.sum(0); excl = A & (n_act == 1)
tracks = []
for i in range(len(spk)):
    tracks.append((x * smooth_mask(excl[i])[:len(x)]).astype(np.float32))
# centroid embedding per speaker from its exclusive speech
cent = []
for i in range(len(spk)):
    idx = np.repeat(excl[i], HOP)[:len(x)]; cent.append(embed(x[idx]) if idx.sum() > SR else None)
ov = n_act >= 2; regions = []
f = 0
while f < nF:
    if ov[f]:
        g = f
        while g < nF and ov[g]: g += 1
        regions.append((f, g)); f = g
    else: f += 1
sess = ort.InferenceSession(sep_m, providers=["CPUExecutionProvider"]) if use_sep else None
for f0, f1 in regions:
    who = [i for i in range(len(spk)) if A[i, f0:f1].any()]
    who = sorted(who, key=lambda i: -A[i, f0:f1].sum())[:2]
    a, b = f0 * HOP, min(len(x), f1 * HOP)
    if not use_sep or len(who) < 2 or any(cent[i] is None for i in who):
        for i in who: tracks[i][a:b] += x[a:b] * (1 - smooth_mask(n_act[f0:f1] == 1)[:b - a])  # keep mixture (uncertain)
        continue
    ca, cb = max(0, a - CTX), min(len(x), b + CTX)
    x8 = resample_poly(x[ca:cb], 1, 2).astype(np.float32); L = len(x8) // 8 * 8
    o = sess.run(None, {"mix": x8[None, :L]})[0][0]
    src = [resample_poly(o[:, k], 2, 1)[:cb - ca] for k in range(2)]
    src = [np.pad(s, (0, cb - ca - len(s))) for s in src]
    # scale sources to the mixture (least squares)
    M = np.stack(src, 1); gains, *_ = np.linalg.lstsq(M, x[ca:cb], rcond=None); src = [src[k] * gains[k] for k in range(2)]
    e = [embed(s[a - ca:b - ca]) if b - a > SR // 4 else embed(s) for s in src]
    s00 = e[0] @ cent[who[0]] + e[1] @ cent[who[1]]; s01 = e[1] @ cent[who[0]] + e[0] @ cent[who[1]]
    perm = (0, 1) if s00 >= s01 else (1, 0)
    margin = abs(s00 - s01) / 2
    print(f"  region {a/SR:.1f}-{b/SR:.1f}s margin {margin:.2f}")
    if margin < MIN_MARGIN:
        for i in who: tracks[i][a:b] += x[a:b] * (1 - smooth_mask(n_act[f0:f1] == 1)[:b - a])
        continue
    win = np.zeros(cb - ca, np.float32); win[a - ca:b - ca] = 1; win = np.convolve(win, np.ones(FADE) / FADE, "same")
    for j, i in enumerate(who): tracks[i][ca:cb] += src[perm[j]] * win
# evaluate vs ground truth sources
def sisdr(r, e):
    a = np.dot(e, r) / np.dot(r, r); t = a * r; return 10 * np.log10(np.sum(t**2) / np.sum((e - t)**2))
ref = json.load(open(gt)); names = sorted(set(g["speaker"] for g in ref))
srcs = {n: sf.read(wav[:-4] + f"_src{n}.wav", dtype="float32")[0] for n in names}
best = max(itertools.permutations(range(len(spk)), min(len(names), len(spk))),
           key=lambda p: sum(sisdr(srcs[n], tracks[p[k]]) for k, n in enumerate(names) if k < len(p)))
for k, n in enumerate(names[:len(best)]):
    print(f"  speaker {n}: track SI-SDR {sisdr(srcs[n], tracks[best[k]]):5.1f} dB (mixture {sisdr(srcs[n], x):5.1f} dB)")
print(f"  regions with overlap: {len(regions)}, separation {'on' if use_sep else 'off'}")
