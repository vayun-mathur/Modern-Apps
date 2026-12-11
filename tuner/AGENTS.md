# AGENTS.md — tuner/ (':tuner')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `tuner/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> tuner (release by default)._
- Gradle: :tuner / dir: tuner/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:xr (otherwise none declared — raw mic feed, no network permission)
- Metadata: metadata_data/tuner.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Precise offline chromatic tuner and chord detector (guitar/ukulele/piano) — sub-cent linear meter at concert pitch (A = 440 Hz), held-reading decay indicators, and honest chord uncertainty. No network permission.
**Key features:** Raw-mic `AudioCapture` (off-main `Dispatchers.IO` capture/teardown with source fallback `UNPROCESSED` → `VOICE_RECOGNITION` → `CAMCORDER`) → `domain/` DSP chain (Klapuri harmonic-summation salience picks the note, YIN + phase-slope measure it; Constant-Q → chroma + voicing templates → HMM for chords, harmonic sieve for the displayed note set) → adaptive single-pane phone / two-pane wide-screen meter, note, and chord UI with fret diagrams + piano keyboard; instrument profiles and sole preferences owner (`TunerPrefs`, with corruption recovery and cold-start hydration) in `data/`.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/TunerTabs.kt` → `ui/NoteScreen.kt` / `ui/ChordScreen.kt` → `platform/TunerViewModel.kt` → `domain/PitchDetector.kt` / `domain/ChordDetector.kt`.
**Gotchas:** `ChordDetector` defaults to `ChordExtractor.CHROMA_HMM`; SIEVE/NNLS stay selectable only for `RealAudioHarnessTest` comparisons. Chord accuracy is measured by `ChordProgressionEvalTest` (synthetic, `build/chord-eval-report.txt`) and `RealAudioHarnessTest` (Record-3, `build/real-audio-report.txt`) — re-run both when touching chord constants. Mic latency varies by device, keep the capture path lean.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the permission-gated `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the tuner UI renders in a spatial panel; everywhere else it renders directly, unchanged. The manifest keeps `android.hardware.microphone` at `required="true"`: the raw microphone feed is the app's core purpose on every device, and headsets provide a microphone, so the declaration does not filter headset installs.

## Key files
### Root — entry + navigation
- com/vayunmathur/tuner/MainActivity.kt
- com/vayunmathur/tuner/Navigation.kt
- com/vayunmathur/tuner/Route.kt
### data/ — instruments + preferences
- com/vayunmathur/tuner/data/Instruments.kt
- com/vayunmathur/tuner/data/TunerPrefs.kt — sole DataStore preferences owner with corruption recovery and cold-start hydration
### domain/ — pure DSP (no Android)
- com/vayunmathur/tuner/domain/PitchDetector.kt
- com/vayunmathur/tuner/domain/PredominantPitch.kt
- com/vayunmathur/tuner/domain/Yin.kt
- com/vayunmathur/tuner/domain/Fft.kt
- com/vayunmathur/tuner/domain/ConstantQ.kt
- com/vayunmathur/tuner/domain/HarmonicSieve.kt
- com/vayunmathur/tuner/domain/Nnls.kt
- com/vayunmathur/tuner/domain/PhaseSlope.kt
- com/vayunmathur/tuner/domain/Cents.kt
- com/vayunmathur/tuner/domain/TuningOffset.kt
- com/vayunmathur/tuner/domain/PresentationHold.kt
- com/vayunmathur/tuner/domain/Tonality.kt
- com/vayunmathur/tuner/domain/ChordDetector.kt
- com/vayunmathur/tuner/domain/Chroma.kt
- com/vayunmathur/tuner/domain/ChordTemplates.kt
- com/vayunmathur/tuner/domain/ChordHmm.kt
- com/vayunmathur/tuner/domain/ChordNaming.kt
- com/vayunmathur/tuner/domain/ChordPresenter.kt
- com/vayunmathur/tuner/domain/VoicingGenerator.kt
### platform/ — capture + ViewModel
- com/vayunmathur/tuner/platform/AudioCapture.kt
- com/vayunmathur/tuner/platform/TunerViewModel.kt
- com/vayunmathur/tuner/platform/TunerUiContract.kt
### ui/ — meter, notes, chords
- com/vayunmathur/tuner/ui/TunerTabs.kt
- com/vayunmathur/tuner/ui/NoteScreen.kt
- com/vayunmathur/tuner/ui/NotePage.kt
- com/vayunmathur/tuner/ui/TuningMeter.kt
- com/vayunmathur/tuner/ui/ChordScreen.kt
- com/vayunmathur/tuner/ui/ChordPage.kt
- com/vayunmathur/tuner/ui/ChordShapesPager.kt
- com/vayunmathur/tuner/ui/FretDiagram.kt
- com/vayunmathur/tuner/ui/PianoKeyboard.kt
- com/vayunmathur/tuner/ui/InstrumentMenu.kt

## Verify (this module only)
```
./gradlew :tuner:compileDevKotlin
./gradlew :tuner:detekt
./gradlew :tuner:lint :tuner:lintVitalRelease
./gradlew :tuner:testDevUnitTest
./gradlew :tuner:checkMetadata
```
