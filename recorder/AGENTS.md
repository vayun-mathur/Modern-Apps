# AGENTS.md — recorder/ (':recorder')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `recorder/` + allowed shared modules. Do not root-scan.

_Install: ./install recorder (dev by default)._
- Gradle: :recorder / dir: recorder/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:xr
- Metadata: metadata_data/recorder.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Minimal offline voice recorder: record, list, play back, rename, delete, and share voice recordings. 100% offline.
**Key features:**
- Record with the microphone (runtime permission) to M4A/AAC in app-private `files/recordings/` via the centered round red record/stop button (fixed red, independent of dynamic theme colors): starting opens the dedicated full-screen active recording page (`Route.Recording`) with a pulsing red status pill, large tabular-figure elapsed timer, and live scrolling audio waveform; stopping (or navigating back) saves a Room row and returns to `RecordingsList`
- Recordings list newest first (title, date, duration, size) with in-app search over title and transcript; detail player with play/pause/seek; rename and delete (delete removes the audio file); share via FileProvider `ACTION_SEND` (audio only)
- On-device transcription in the detail screen (Transcribe / Re-transcribe), with an editable, persisted transcript
**Architecture / data-flow:** `ui/` list, dedicated active-recording, and detail screens (stateless `*Screen` + binding `*Page`) → `platform/RecorderViewModel` → `data/RecorderRepository` over Room (`Recording` / `RecorderDatabase`); capture in `platform/AudioRecorder` (the one thread-safe `MediaRecorder` owner, driven off the main thread under a mutex, exposing `readAmplitude()` for the 60 ms waveform sampler), playback in `platform/AudioPlayer` (the one thread-safe `MediaPlayer` owner, prepared on `Dispatchers.IO` with main-thread callbacks, owned by the detail page so leaving stops playback and backgrounding pauses it). Pure title/duration/size/filename-safety rules live in `domain/RecordingFormat` and pure perceptual amplitude normalization / scrolling waveform history live in `domain/WaveformLevels`.
**Entry points + reading order:** `Route` (`Loading` / `RecordingsList` / `Recording` / `RecordingDetail(id)` / rename + delete dialog routes) → `MainActivity.kt` → `Navigation.kt` → `platform/RecorderViewModel.kt` → `data/RecorderRepository.kt`. On medium/expanded screens `MainNavigation` pairs `RecordingsList` (`ListPage`) with `RecordingDetailPlaceholder` or `RecordingDetail` (`ListDetailPage`) side by side, highlights the active row, replaces detail routes in place (`pushOrReplace`), and stops playback/transcription when a new recording starts; `Route.Recording` (`FullscreenPage`) takes over full-screen (content bounded at `DesktopContentMaxWidth`) while recording. `RecorderViewModel` persists the search query and active-take orphan cleanup marker via `SavedStateHandle`, while `RecordingDetailPage`/`RecordingDetailScreen` preserve playback seek position and unsaved transcript edits with `rememberSaveable`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the recorder UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Transcription (on-device / system recognition service, Recorder-private)
`platform/RecordingTranscriber` transcribes a saved recording silently by decoding the audio file off the main thread (`platform/AudioPcmDecoder` using OS `MediaExtractor`/`MediaCodec` + pure `domain/PcmResampler`) to a temporary 16 kHz mono 16-bit little-endian PCM file and passing a read-only `ParcelFileDescriptor` via `RecognizerIntent.EXTRA_AUDIO_SOURCE` (plus `EXTRA_SEGMENTED_SESSION` on API 33+, retrying once without `EXTRA_SEGMENTED_SESSION` if a service rejects segmented mode). `<queries>` for `android.speech.RecognitionService` is declared in `AndroidManifest.xml` so Android 11+ package visibility can discover installed recognition services. Recognizer selection (`selectRecognizerTarget`) honors a user-selected offline system service first, then discovers and binds MA Speech (`com.vayunmathur.speech`) explicitly via `createSpeechRecognizer(context, component)` even when `voice_recognition_service` is unset, then prefers the ROM's on-device recognizer (`createOnDeviceSpeechRecognizer`), then any other installed offline recognition service, and finally the configured system default or first installed service with `EXTRA_PREFER_OFFLINE`. Partial and segment results stream live to the detail UI, a 120 s inactivity watchdog bounds stalled recognizers, and cleanup closes the descriptor and deletes the temp PCM file. Non-blank assembled text (pure assembly in `domain/TranscriptText`) replaces the stored transcript and stays editable in the detail screen; an empty/no-speech result preserves any existing transcript. If no recognizer exists on the device, Transcribe reports unavailable through the messenger, and the recording keeps working with an empty transcript.
**Hard rule: the transcript never leaves this app.** It lives only in Recorder's Room DB (`Recording.transcript`) and its detail UI. There are no transcript-bearing intents/IPC, share/export carries only the audio file (no text extra, no sidecar file, no clipboard copy), and Recorder itself holds no network permission. In-app search over the transcript is the only other reader.

## Form factors
Phone/tablet only in this module. Medium/expanded windows render a two-pane list-detail layout (`ListPage` + `RecordingDetailPlaceholder` / `ListDetailPage`); detail content stays bounded at `DesktopContentMaxWidth`. A watch experience is a follow-up: it needs the single-APK watch pattern (watch detection routing, a watch activity, a local watch store, and watch listing screenshots) and is not stubbed here.

## Gotchas:
- The recorder ticker measures elapsed monotonically (`SystemClock.elapsedRealtime()`); a take that fails to stop (too short) deletes its partial file and reports failure instead of saving a row, and a take interrupted by process death has its orphaned partial file cleaned up on next startup via `SavedStateHandle`
- Recording filenames are validated with `isSafeRecordingFileName` and canonical parent containment under `files/recordings/`; `shareRecordingIntent` returns null for missing/out-of-scope files and launches through `ExternalIntents.launch`
- Deleting from the detail pops both the dialog route and the matching detail route, since the detail's row is gone
- Playback position polls only while playing and pauses on `ON_STOP`; completion resets position to zero
- Transcription decodes the saved recording directly to 16 kHz mono PCM (`EXTRA_AUDIO_SOURCE`) without speaker playback and stops on `ON_STOP` or when a new recording starts; a non-blank re-transcribe replaces the stored transcript while a no-speech result leaves an existing transcript intact

## Key files
### Root — entry + navigation
- com/vayunmathur/recorder/MainActivity.kt
- com/vayunmathur/recorder/Navigation.kt
- com/vayunmathur/recorder/Route.kt
### data/ — Room store + files
- com/vayunmathur/recorder/data/Recording.kt
- com/vayunmathur/recorder/data/RecorderDatabase.kt
- com/vayunmathur/recorder/data/RecorderRepository.kt
### domain/ — pure rules (no Android)
- com/vayunmathur/recorder/domain/PcmResampler.kt — streaming PCM format conversion and resampling to 16 kHz mono 16-bit LE PCM
- com/vayunmathur/recorder/domain/RecordingFormat.kt — duration/timer/size/progress formatting, default title, title sanitising, file naming and path-safety validation
- com/vayunmathur/recorder/domain/TranscriptText.kt — transcript segment joining/appending and edit cleanup
- com/vayunmathur/recorder/domain/WaveformLevels.kt — perceptual microphone amplitude normalization and scrolling waveform buffer
### platform/ — ViewModel, capture, playback, share
- com/vayunmathur/recorder/platform/RecorderViewModel.kt
- com/vayunmathur/recorder/platform/RecorderUiContract.kt
- com/vayunmathur/recorder/platform/AudioRecorder.kt
- com/vayunmathur/recorder/platform/AudioPlayer.kt
- com/vayunmathur/recorder/platform/AudioPcmDecoder.kt
- com/vayunmathur/recorder/platform/RecordingShare.kt
- com/vayunmathur/recorder/platform/RecordingTranscriber.kt
### ui/ — list, active recording, player, dialogs
- com/vayunmathur/recorder/ui/RecorderLoadingScreen.kt
- com/vayunmathur/recorder/ui/RecordingsListScreen.kt
- com/vayunmathur/recorder/ui/RecordingsListPage.kt
- com/vayunmathur/recorder/ui/ActiveRecordingScreen.kt — stateless dedicated full-screen active recording view (pulsing live status pill, tabular elapsed timer, live waveform, centered stop button)
- com/vayunmathur/recorder/ui/ActiveRecordingPage.kt — binds live recording state and BackHandler to `ActiveRecordingScreen`
- com/vayunmathur/recorder/ui/RecordingDetailPlaceholder.kt — two-pane detail placeholder shown on medium/expanded screens before a recording is selected
- com/vayunmathur/recorder/ui/RecordingDetailScreen.kt
- com/vayunmathur/recorder/ui/RecordingDetailPage.kt
- com/vayunmathur/recorder/ui/components/RecordButton.kt — centered circular fixed-red record/stop button
- com/vayunmathur/recorder/ui/components/RecordingRow.kt
- com/vayunmathur/recorder/ui/components/RecordingWaveform.kt — live scrolling symmetrical rounded-bar Canvas waveform
- com/vayunmathur/recorder/ui/dialogs/RenameRecordingDialog.kt
- com/vayunmathur/recorder/ui/dialogs/DeleteRecordingDialog.kt
## Verify (this module only)
```
./gradlew :recorder:compileDevKotlin
./gradlew :recorder:lint :recorder:lintVitalRelease :recorder:testDevUnitTest
./gradlew :recorder:checkMetadata
```
