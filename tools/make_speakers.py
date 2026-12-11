"""Multi-speaker test scenes from real speech clips (e.g. LibriSpeech test-clean, CC BY 4.0).

usage: make_speakers.py <utt_dir with SPEAKER_N.wav 16 kHz> <out_dir>
Writes scene_*.wav (+ per-speaker sources and ground-truth .json) and pair_*.wav full overlaps.
"""
import numpy as np, soundfile as sf, json, sys, os, glob, collections
utt, out = sys.argv[1], sys.argv[2]; sr = 16000; rng = np.random.default_rng(11)
os.makedirs(out, exist_ok=True)
clips = collections.defaultdict(list)
for f in sorted(glob.glob(f"{utt}/*.wav")):
    x, s = sf.read(f); assert s == sr
    clips[os.path.basename(f).split("_")[0]].append(x / (np.sqrt(np.mean(x**2)) + 1e-9) * 0.05)
spk = sorted(clips)
def pink(n):
    w = rng.standard_normal(n); f = np.fft.rfft(w); k = np.arange(len(f)); k[0] = 1
    return np.fft.irfft(f / np.sqrt(k), n)
def scene(name, who, turns, overlap, snr):
    t = 0.5; items = []; used = collections.Counter()
    for i in range(turns):
        s = who[i % len(who)]; x = clips[s][used[s] % len(clips[s])]; used[s] += 1
        items.append((s, t, x))
        t += len(x) / sr + (-overlap if rng.random() < 0.5 else rng.uniform(0.2, 0.8))
    n = int((t + 1.5) * sr); srcs = {s: np.zeros(n) for s in who}; segs = []
    for s, st, x in items:
        a = int(st * sr); srcs[s][a:a + len(x)] += x
        segs.append({"speaker": s, "start": round(st, 3), "end": round(st + len(x) / sr, 3)})
    mix = sum(srcs.values()); nz = pink(n)
    nz *= np.sqrt(np.mean(mix**2) / np.mean(nz**2)) / 10**(snr / 20); mix = mix + nz
    g = 0.9 / np.max(np.abs(mix))
    sf.write(f"{out}/{name}.wav", mix * g, sr, subtype="PCM_16")
    for s, x in srcs.items(): sf.write(f"{out}/{name}_src{s}.wav", x * g, sr, subtype="PCM_16")
    json.dump(segs, open(f"{out}/{name}.json", "w"), indent=1)
for i in range(4):
    who = list(rng.choice(spk, 2, replace=False)); scene(f"scene2_{i}", who, 8, 1.0, 15)
for i in range(4):
    who = list(rng.choice(spk, 3, replace=False)); scene(f"scene3_{i}", who, 9, 0.8, 15)
for i in range(8):
    a, b = rng.choice(spk, 2, replace=False); xa = clips[a][-1]; xb = clips[b][-2]
    n = min(len(xa), len(xb)); xa, xb = xa[:n], xb[:n]; g = 0.9 / np.max(np.abs(xa + xb))
    sf.write(f"{out}/pair_{i}.wav", (xa + xb) * g, sr, subtype="PCM_16")
    sf.write(f"{out}/pair_{i}_s1.wav", xa * g, sr, subtype="PCM_16"); sf.write(f"{out}/pair_{i}_s2.wav", xb * g, sr, subtype="PCM_16")
print("ok")
