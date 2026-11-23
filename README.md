# Voxly — offline AI text-to-speech

Natural, expressive speech generated **entirely on the phone** with
[Kyutai Pocket TTS](https://github.com/kyutai-labs/pocket-tts) (via
[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) / ONNX Runtime).
No internet, no servers, no account.

## Features
- **Studio** – type/paste up to 20k chars, streaming playback starts before generation ends, live waveform, pitch-preserving speed 0.5–2×.
- **19 built-in voices** (all commercially licensed: CC0 / CC-BY 4.0) with instant previews.
- **Voice cloning** – record ~10 s or import any audio file (MP3/M4A/WAV/…), with a consent step.
- **Library** – every generation auto-saved; play/seek, favourite, share, export WAV, swipe to delete.
- **System TTS engine** – set Voxly in Android Settings → Text-to-speech; screen readers, e-book and
  navigation apps then speak with Voxly voices (incl. cloned ones). Honors the system speech rate.
- **"Read aloud"** in every app's text-selection menu and **Share → Voxly**.
- Light / dark themes, edge-to-edge, predictive back.

## Architecture
```
Flutter (lib/)                      Kotlin (android/app/src/main/kotlin/app/voxly)
──────────────                      ───────────────────────────────────────────────
UI, navigation, animations   ⇄      bridge/VoxlyBridge.kt   MethodChannel  app.voxly/engine
core/controller.dart                                         EventChannel   app.voxly/events
                                    engine/VoxlyEngine.kt    model lifecycle, generation lock, idle release
                                    engine/ChunkCallback.kt  JNI streaming callback
                                    audio/StreamPlayer.kt    AudioTrack streaming, time-stretch speed
                                    audio/TimeStretcher.kt   WSOLA for the system TTS service
                                    tts/VoxlyTtsService.kt   Android TextToSpeechService (no Flutter)
```
**Performance rules**
- Audio samples **never cross the platform channel**. Dart sends commands and gets ~30 Hz telemetry
  (small maps). Generation → playback is entirely native.
- Inference runs on a dedicated max-priority thread; playback on an URGENT_AUDIO thread, so they never block each other.
- The 30 Hz waveform repaints through a `Listenable` (no widget rebuilds); its ticker stops when idle.
- ORT threads = number of *big* cores, clamped to 2–4 (little cores add nothing; measured).
- Text is segmented natively; the first segment is a short clause → first audio in ~2 s on a low-end phone.
- Device speed (real-time factor) is learned on-device; near-real-time phones get a small
  head-start buffer for gap-free reading, fast phones start instantly, slow phones start
  instantly and pause only between sentences.
- A `mediaPlayback` foreground service + partial wake lock run while speaking: keeps generation
  on the big cores with the screen locked (without it: 0.6× → 0.3× real-time) and provides
  lock-screen Pause/Stop.

### Measured (Xiaomi 25078RA3EA, MediaTek MT6769: 2×A75 2.0 GHz + 6×A55, Android 16)
| | Result |
|---|---|
| Model load | 3.5–4 s (cold), then kept warm; released after 4 min idle |
| First audio | ~2.2 s |
| Generation speed | ~0.6× real-time (screen on or locked) |
| Threads 2 vs 4 vs 6 vs 8 | 2 ≈ 4 > 6 > 8; XNNPACK EP 2× slower; fp32 vs int8 decoder: no difference |

Bottleneck on low-end CPUs is the Mimi audio decoder (~60 % of time), which sherpa-onnx runs
after the LM loop for each sentence. A custom ONNX Runtime pipeline that decodes in parallel
with the LM (and streams within a sentence) is the next big speed-up.
- Model is released after 4 min idle to give RAM back; reloads in ~1–3 s on demand.
- Native libs are 16 KB page-aligned (Play requirement for Android 15+).

## Model delivery
The ~190 MB int8 model lives in the **install-time Play Asset Pack** `android/model_pack`
(downloaded by Play together with the app, works offline from first launch). Debug/profile
builds embed it directly, so `flutter run` just works.

## Setup
```powershell
# one-time: large binaries are git-ignored
powershell -ExecutionPolicy Bypass -File tool\fetch_native_assets.ps1
flutter pub get
flutter run                 # debug (model embedded in APK)
```

## Release to Google Play
1. Create an upload keystore and `android/key.properties`:
   ```properties
   storeFile=../upload-keystore.jks
   storePassword=...
   keyAlias=upload
   keyPassword=...
   ```
2. Change `applicationId` in `android/app/build.gradle.kts` if `app.voxly` is taken.
3. `flutter build appbundle --release` → upload `build/app/outputs/bundle/release/app-release.aab`.
4. Test the real Play install flow (asset pack included) locally with
   [bundletool](https://github.com/google/bundletool):
   `bundletool build-apks --bundle=app-release.aab --output=voxly.apks --local-testing --connected-device`
   then `bundletool install-apks --apks=voxly.apks`.
5. Play Console checklist:
   - **Privacy policy URL** (required because of `RECORD_AUDIO`). State: audio/text are processed on-device and never transmitted.
   - **Data safety**: no data collected or shared.
   - Voice cloning: the in-app consent checkbox supports Play's impersonation / deceptive-behaviour policies.
   - Credits: keep *Settings → Credits & licenses* (CC-BY 4.0 attribution for the model and voices).

## Licenses
Model: Kyutai Pocket TTS, CC-BY 4.0 (ONNX export by KevinAHM, CC-BY 4.0).
Runtime: sherpa-onnx (Apache-2.0), ONNX Runtime (MIT).
Voices: VCTK & Alba MacKenna (CC-BY 4.0), Unmute voice donations & Voice-Zero (CC0).
Font: Plus Jakarta Sans (OFL 1.1).
