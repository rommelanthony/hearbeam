# HearBeam — Phase 1 Android MVP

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
| Speaker separation, Acoustic Zoom, live listening, transcription | Out of scope (Phases 2–5) |

## Models and licences

| Model | Use | Licence | How it runs |
|---|---|---|---|
| DeepFilterNet3 (`libDF` + official `DeepFilterNet3_onnx` weights, upstream commit `7b14b89`) | Default engine | MIT OR Apache-2.0 | Rust `tract` ONNX runtime, compiled to `libhbdf.so` via `native/hbdf` (JNI) |
| RNNoise (xiph, model `0a8755f8…`) | "Light" engine for slow phones | BSD-3-Clause | C, compiled with the NDK to `libhearbeam_rnnoise.so` |

Licence texts ship in the app (About ⓘ on Home) from `app/src/main/assets/licenses.txt`.

Reduction levels: DeepFilterNet attenuation limit 12 / 24 / 40 / unlimited dB; RNNoise wet/dry mix 50 / 75 / 90 / 100 %.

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
- APK is 25 MB, mostly the tract runtime (12 MB) and model (8 MB).

## Project layout

```
app/src/main/java/nz/hearbeam/app/
  audio/   WavFile, Resampler, AudioImporter, Enhancer, NoiseEngines (JNI bindings)
  data/    RecordingRepository (SQLite + files)
  record/  RecordingService (foreground mic service)
  ui/      Compose screens: Home, Record, Detail (A/B, noise removal, export)
app/src/main/cpp/          RNNoise sources + JNI wrapper
native/hbdf/               Rust JNI wrapper around DeepFilterNet3
third_party/libDF/         Vendored DeepFilterNet libDF (dataset/hdf5 deps removed)
tools/                     Test-set generator, evaluation, RNNoise host harness
```
