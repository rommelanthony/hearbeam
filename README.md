# HearBeam — Android MVP (Phases 1–2)

On-device AI noise removal for recordings. Records or imports audio, removes environmental
noise with a real neural model running on the phone, lets you A/B the original and enhanced
audio, and exports either as WAV. Nothing is uploaded.

## What's in this build

| Feature | Status |
|---|---|
| Record (48 kHz mono) with foreground service, ongoing "HearBeam is recording" notification (Pause/Stop), pulsing red in-app indicator, banner on Home while recording, consent reminder | Done |
| Import any audio Android can decode (MP3, M4A/AAC, WAV, OGG, FLAC, AMR, video soundtracks); downmixed and resampled to 48 kHz | Done |
| Noise removal: **DeepFilterNet3** (default) or **RNNoise** (light), 4 reduction levels | Done, real models, no simulation |
| Original vs Enhanced playback, switching at the same position | Done |
| Export WAV via system "Save to…" picker, or Share | Done |
| Local storage: app-private files + SQLite; rename, delete; crash-recovery of interrupted recordings | Done |
| **Phase 2:** find speakers (who spoke when), one isolated track per speaker, AI separation of overlapping speech, keep/drop speakers, per-speaker volume, "same person" merge, uncertainty warnings, voice profiles (consented) that label people automatically | Done |
| Acoustic Zoom, live listening, transcription | Out of scope (Phases 3–5) |

## Models and licences

| Model | Use | Licence | How it runs |
|---|---|---|---|
| DeepFilterNet3 (`libDF` + official `DeepFilterNet3_onnx` weights, upstream commit `7b14b89`) | Default engine | MIT OR Apache-2.0 | Rust `tract` ONNX runtime, compiled to `libhbdf.so` via `native/hbdf` (JNI) |
| RNNoise (xiph, model `0a8755f8…`) | "Light" engine for slow phones | BSD-3-Clause | C, compiled with the NDK to `libhearbeam_rnnoise.so` |

| pyannote segmentation 3.0 | Speech/overlap segmentation | MIT | sherpa-onnx v2.0.4 (Apache-2.0) + ONNX Runtime 1.28 (MIT), prebuilt libs fetched and SHA-256 checked by Gradle |
| CAM++ en VoxCeleb (3D-Speaker) | Voice fingerprints | Apache-2.0 (VoxCeleb data CC BY 4.0) | sherpa-onnx, int8 (`tools/quantize_campplus.py`) |
| SepFormer libri2mix (SpeechBrain) | Splitting overlapping voices | Apache-2.0 (LibriMix data CC BY 4.0) | ONNX Runtime C API (`hb_sep.c`), int8 (`tools/export_sepformer.py`) |

Licence texts ship in the app (About ⓘ on Home) from `app/src/main/assets/licenses.txt`.

Reduction levels: DeepFilterNet attenuation limit 12 / 24 / 40 / unlimited dB; RNNoise wet/dry mix 50 / 75 / 90 / 100 %.

## Phase 2: speakers

Pipeline (all on the phone, `speaker/SpeakerAnalyzer.kt`):

1. Resample the enhanced audio (or original) to 16 kHz.
2. **Who spoke when:** sherpa-onnx speaker diarisation = pyannote segmentation 3.0 (int8) + CAM++ voice
   embeddings (int8) + clustering (threshold 0.7, or a fixed speaker count chosen by the user).
3. **Voice fingerprint per speaker** from their solo speech (CAM++).
4. **Overlapping speech:** each overlap (plus 0.5 s context) goes through SepFormer (8 kHz, int8, via ONNX Runtime).
   The two outputs are matched to the two speakers by voice similarity. If the match margin is under 0.15 the
   separation is not trusted and both voices are kept mixed, shown as an amber mark on the timeline.
5. **Tracks:** one 48 kHz WAV per speaker (solo parts with 10 ms fades + separated overlaps). The "Speakers"
   playback/export is a mix of the speakers you tick, at the volumes you set.
6. **Uncertainty:** each speaker shows a confidence and warnings (little clear speech, low clustering confidence,
   voice not learnable). Nothing is invented: unseparated overlap stays as captured.
7. **Voice profiles:** save a speaker (with a consent tick-box) or enrol from an audio sample. New analyses
   label matching voices (cosine ≥ 0.5). Profiles are embeddings stored only in the app's database.

Phase 2 results (real speech: LibriSpeech test-clean, CC BY 4.0, mixed into 4 two-speaker and 4 three-speaker
conversations with ~1 s overlaps and pink noise at 15 dB; `tools/make_speakers.py`, `tools/diarize_eval.py`,
`tools/speaker_tracks_ref.py`):

| Measure | Result |
|---|---|
| Speech attributed to the right speaker, 2 speakers | 77–88 % (mean 83 %) |
| Same, 3 speakers (auto count) | 65–83 % (mean 73 %) |
| Correct number of speakers found | 2-speaker 4/4, 3-speaker 3/4 (one split into 4 → use "Same person as…" or set count to 3) |
| SepFormer int8 separation of fully overlapped pairs | +9.9 dB SI-SDR improvement (fp32: +10.9 dB) |
| Isolated speaker track vs the raw mix (2 speakers) | +7 to +16 dB SI-SDR |
| Voice-profile matching at 0.5 | 1.7 % missed, 0.08 % false matches (per utterance) |
| Speed on server CPU, 2 threads | diarisation ≈0.1× real time; separation ≈0.4× real time on overlaps only |

Known Phase 2 limits: overlaps shorter than ~0.3 s are often not detected (they stay in one speaker's track);
separation is trained on read English speech at 8 kHz, so separated parts sound band-limited; recordings are
limited to 30 minutes for speaker detection; accuracy drops with 3+ speakers and similar-sounding voices.

## Test results (host build of the same native code)

Synthetic test set: espeak-ng speech mixed with pink, white, low-frequency "traffic", fan hum and
keyboard-click noise at 0 and 5 dB SNR (`tools/make_testset.py`, `tools/evaluate.py`).

| Metric (mean of 10 clips) | Noisy input | RNNoise | DeepFilterNet3 |
|---|---|---|---|
| SI-SDR gain | — | +5.6 dB | **+11.4 dB** |
| STOI (intelligibility, 0–1) | 0.913 | 0.839 | **0.942** |
| Output alignment vs input | — | 0 samples | 0 samples |
| Speed on x86 server core | — | 0.05× real time | 0.085× real time |

RNNoise lowers intelligibility on some clips (fan/traffic); DeepFilterNet3 improves every clip.
Synthetic TTS is not real speech; real-world numbers must come from consented recordings on devices.

## Build

Requirements: JDK 17+, Android SDK (platform 36, build-tools 36.0.0, NDK 28.2.13676358, CMake 3.31.6),
Rust (stable) with `rustup target add aarch64-linux-android x86_64-linux-android`.

```
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew testDebugUnitTest assembleRelease
```

Gradle runs `cargo` for the DeepFilterNet library automatically (`cargoBuildHbdf` task).
Outputs: `app/build/outputs/apk/release/app-arm64-v8a-release.apk` (phones) and
`app-x86_64-release.apk` (emulators/Chromebooks). The release APK is signed with the debug key so it
installs directly; use a real keystore before any store release.

## Install on a phone

1. Copy `app-arm64-v8a-release.apk` to the phone (or `adb install app-arm64-v8a-release.apk`).
2. Open it and allow "Install unknown apps" for your file manager when prompted.
3. Open HearBeam, tap **Record conversation**, allow microphone and notifications.

Requires Android 8.0+ on a 64-bit ARM phone (nearly all phones since 2017).

## Known limitations

- **Not yet run on a physical phone or emulator** (the build server has no device or virtualisation).
  Native code was verified with host builds of the same sources, JNI exports, 16 KB page alignment
  and unit tests. First on-device run should check: recording, import of an MP3, DeepFilterNet speed.
- DeepFilterNet3 speed on phones is unbenchmarked. Expect roughly 0.2–1× real time on mid-range
  phones (a 10-minute recording may take 2–10 minutes). RNNoise is the fallback if it's too slow.
- Processing runs while the app is open; leaving the app for long periods may stop it (no background worker yet).
- Export is WAV only (about 5.8 MB per minute). No compressed (M4A) export yet.
- Noise removal does not separate voices: other people talking is kept (Phase 2).
- Stored recordings are in app-private storage but not additionally encrypted (Keystore encryption is a later phase).
- APK is 95 MB (arm64): ONNX Runtime 22 MB, SepFormer 30 MB, tract 12 MB, other models 18 MB.

## Project layout

```
app/src/main/java/nz/hearbeam/app/
  audio/   WavFile, Resampler, AudioImporter, Enhancer, NoiseEngines (JNI bindings)
  data/    RecordingRepository (SQLite + files)
  record/  RecordingService (foreground mic service)
  speaker/ Phase 2: SpeakerAnalyzer, TrackBuilder, TrackMixer, Separator (JNI), models
  ui/      Compose screens: Home, Record, Detail (A/B, noise removal, speakers, export), Voices
app/src/main/cpp/          RNNoise sources + JNI wrapper; hb_sep.c (SepFormer via ONNX Runtime C API)
app/src/main/java/com/k2fsa  sherpa-onnx Kotlin API (Apache-2.0)
native/hbdf/               Rust JNI wrapper around DeepFilterNet3
third_party/libDF/         Vendored DeepFilterNet libDF (dataset/hdf5 deps removed)
tools/                     Test-set generator, evaluation, RNNoise host harness
```
