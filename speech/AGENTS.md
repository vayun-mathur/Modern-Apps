# AGENTS.md — speech/ (':speech')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `speech/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> speech (release by default)._
- Gradle: :speech / dir: speech/
- Package roots present: domain, intents, platform, service, ui
- Entry files: MainActivity.kt (setup/test UI) + service/WhisperRecognitionService.kt + service/SupertonicTtsService.kt + service/CheckVoiceDataActivity.kt (system service entries)
- Deps: :library:ml, :library:xr
- Metadata: metadata_data/speech.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Fully offline speech-to-text (Whisper) + text-to-speech (Supertonic) that also serves as the system `SpeechRecognizer` and TTS engine. All models ship in-app; works on clean install with no DataStore or runtime downloads.
**Key features:**
- Whisper-base STT bundled, GPU-accelerated via the repo compute runtime (`:library:ml`); `WhisperRecognitionService` answers system recognition requests for both live microphone capture (atomic session lifecycle + energy VAD) and caller-supplied PCM descriptors (`EXTRA_AUDIO_SOURCE` + optional `EXTRA_SEGMENTED_SESSION`, streaming in <=29 s pause-split chunks without opening the microphone)
- Supertonic 3 TTS, 10 voices × 31 languages (`SupertonicVoices` catalog); `SupertonicTtsService` answers system synthesis requests with bounded IPC text/locale validation and per-sentence chunking
- `MainActivity` + `ui/` form the setup and test surface — adaptive single-column (`Compact`/`Medium`) or two-column setup + test bench (`Expanded`, 840dp+), with `rememberSaveable` state survival, TalkBack headings/live regions, and `ExternalIntents`/`AppMessages` settings launch fallback
**Architecture / data-flow:** System binds `service/` endpoints → `intents/` validates exported `Intent` / `SynthesisRequest` inputs → `platform/WhisperEngine` (+ features/tokenizer/model) or `platform/SupertonicEngine` (+ `SupertonicBundle`) → `:library:ml` GPU runtime; both model bundles ship in `assets/`.
**Entry points + reading order:** `service/WhisperRecognitionService.kt` / `service/SupertonicTtsService.kt` → `intents/*IntentContract.kt` → `platform/WhisperEngine.kt` / `platform/SupertonicEngine.kt` → `domain/SupertonicVoices.kt` → `MainActivity.kt` / `ui/SetupScreen.kt` (setup & test UI).

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `AppPermissionsGate`/`SetupScreen` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the speech UI renders in a spatial panel; everywhere else it renders directly, unchanged. The system recognition/TTS services and `CheckVoiceDataActivity` are untouched.

**Gotchas:**
- Model files are large — asset changes need size + first-install testing, not just unit tests
- System-service contracts (recognition/TTS callbacks) are version-sensitive; keep the service surface stable
- Exported TTS requests are capped at `TtsIntentContract.MAX_TEXT_LENGTH` (4,000 chars) and `MAX_LOCALE_FIELD_LENGTH` (64 chars); `SupertonicEngine` further splits long punctuation-free runs at 400 chars per pass

## Key files
### service/ — system entries (the product)
- com/vayunmathur/speech/service/WhisperRecognitionService.kt
- com/vayunmathur/speech/service/AudioSourceSession.kt
- com/vayunmathur/speech/service/SupertonicTtsService.kt
- com/vayunmathur/speech/service/CheckVoiceDataActivity.kt
### intents/ — exported IPC validation contracts
- com/vayunmathur/speech/intents/RecognitionIntentContract.kt
- com/vayunmathur/speech/intents/TtsIntentContract.kt
- com/vayunmathur/speech/intents/CheckVoiceDataIntentContract.kt
### platform/ + domain/ — Whisper and Supertonic stacks
- com/vayunmathur/speech/platform/PcmStreamConverter.kt
- com/vayunmathur/speech/platform/WhisperEngine.kt
- com/vayunmathur/speech/platform/WhisperModel.kt
- com/vayunmathur/speech/platform/WhisperFeatures.kt
- com/vayunmathur/speech/platform/WhisperTokenizer.kt
- com/vayunmathur/speech/platform/SupertonicEngine.kt
- com/vayunmathur/speech/domain/SupertonicVoices.kt
### ui/ + root — setup & test UI
- com/vayunmathur/speech/MainActivity.kt
- com/vayunmathur/speech/ui/SetupScreen.kt
- com/vayunmathur/speech/ui/SpeechSetupScreen.kt
- com/vayunmathur/speech/ui/SpeechUiContract.kt
- com/vayunmathur/speech/ui/SttTestSection.kt
- com/vayunmathur/speech/ui/TtsTestSection.kt

## Verify (this module only)
```
./gradlew :speech:compileDevKotlin
./gradlew :speech:lint :speech:lintVitalRelease
./gradlew :speech:detekt :speech:testDevUnitTest
./gradlew :speech:checkMetadata
```
