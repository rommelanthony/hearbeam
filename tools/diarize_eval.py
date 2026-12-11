"""Diarisation check: sherpa-onnx (pyannote seg 3.0 + speaker embedding) vs ground truth."""
import sherpa_onnx, soundfile as sf, json, sys, numpy as np, itertools, time
seg, emb, wav, gt = sys.argv[1:5]
cfg = sherpa_onnx.OfflineSpeakerDiarizationConfig(
    segmentation=sherpa_onnx.OfflineSpeakerSegmentationModelConfig(
        pyannote=sherpa_onnx.OfflineSpeakerSegmentationPyannoteModelConfig(model=seg), num_threads=2),
    embedding=sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=emb, num_threads=2),
    clustering=sherpa_onnx.FastClusteringConfig(num_clusters=int(sys.argv[6]) if len(sys.argv)>6 else -1, threshold=float(sys.argv[5]) if len(sys.argv)>5 else 0.5),
    min_duration_on=0.3, min_duration_off=0.5)
sd = sherpa_onnx.OfflineSpeakerDiarization(cfg)
x, sr = sf.read(wav, dtype="float32"); assert sr == sd.sample_rate
t=time.time(); res = sd.process(x).sort_by_start_time(); el=time.time()-t
hyp=[(r.speaker,r.start,r.end) for r in res]
ref=[(g["speaker"],g["start"],g["end"]) for g in json.load(open(gt))]
# frame-level DER-ish (10 ms), best speaker mapping
T=int(max(e for *_,e in ref+hyp)*100)+1
def act(segs):
    labs=sorted(set(s for s,_,_ in segs)); m=np.zeros((len(labs),T),bool)
    for s,a,b in segs: m[labs.index(s),int(a*100):int(b*100)]=True
    return labs,m
rl,R=act(ref); hl,H=act(hyp)
best=None
for perm in itertools.permutations(range(max(len(hl),len(rl))),len(rl)):
    c=sum((R[i]&H[p]).sum() for i,p in enumerate(perm) if p<len(hl))
    if best is None or c>best[0]: best=(c,perm)
speech=R.any(0).sum(); miss=(R.any(0)&~H.any(0)).sum(); fa=(~R.any(0)&H.any(0)).sum()
correct=best[0]; total=R.sum()
print(f"{wav.split('/')[-1]}: ref speakers {len(rl)}, found {len(hl)}, time {el:.2f}s for {len(x)/sr:.1f}s audio")
print(f"  speaker-attributed accuracy {correct/total:.1%}, missed speech {miss/speech:.1%}, false alarm {fa/speech:.1%}")
