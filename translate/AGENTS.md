# AGENTS.md — translate/ (':translate')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `translate/` + allowed shared modules. Do not root-scan.

_Install: ./install translate (dev by default)._
- Gradle: :translate / dir: translate/
- Package roots present: ui, data, domain, platform, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:ml, :library:downloadservice, :library:ocr, :library:network, :library:xr
- Metadata: metadata_data/translate.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Fully offline translator (NLLB-200, 202 languages) with camera OCR overlay, speech input, TTS output, and selection-menu translation from any app. Internet only for one-time SHA-256-verified model downloads.
**Key features:**
- Text translation over the on-device NLLB engine (`NllbTranslator` + `NllbModel`); language catalog, recents, and Auto source-language detection (`detectLanguageCode`, English fallback when it finds no trusted evidence) in `domain/`
- Camera mode: `CameraPreviewLayer` + `CameraOverlay` over `:library:ocr`; speech in via `SpeechRecognizerEngine`, spoken output via `TtsSpeaker`
- History + persistent settings (`data/TranslateSettings`); translation available from the system selection menu. Platform backup carries history/favourites + language settings through `platform/AppBackupAgent` (SqlCipherDbCodec plaintext export/re-encrypt); the raw SQLCipher DB, `secure_prefs` and the downloaded model packs are excluded from both backup channels in `res/xml/data_extraction_rules.xml`
- OpenAssistant `translate_text` via `intents/TranslateIntent`: input truncated at 1,000 chars with a flag, output capped at 2,000 chars, source/target codes validated against `domain/Languages` (target never `auto`); a missing model returns the typed `MODEL_NOT_DOWNLOADED` error in `library.intents.translate.TranslateResultData`
**Architecture / data-flow:** `ui/` text/camera/language pages → `platform/TranslateViewModel` (+ `TranslateUiContract`) → `domain/TranslationEngine` → `platform/NllbTranslator` on the `:library:ml` runtime; models fetched once via `:library:downloadservice` and hash-verified before first use. Translator loading is a terminal state machine (`platform/TranslatorLoader` + `TranslatorLoadState`): the ViewModel is created before the download gate passes, so the text/camera/image pages re-attempt the load on entry, and every attempt ends in Ready or a Failed error with retry (Retry action / scaffold pull-to-refresh) — never an endless loading state.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/TextTranslateScreen.kt` → `platform/TranslateViewModel.kt` → `domain/TranslationEngine.kt` → `platform/NllbTranslator.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the model-download gate and `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the translate UI renders in a spatial panel; everywhere else it renders directly, unchanged. Text mode is the XR experience: XR headsets expose no camera frames, so camera mode degrades to its existing unavailable state (black preview surface with the overlay's back/language controls, camera bind logged not crashed) and text/image modes remain usable.
**Gotchas:**
- First run without downloaded models must degrade gracefully — never assume the NLLB weights exist
- Camera overlay coordinates must track preview rotation; test on rotation, not just portrait
- Long input is translated in sentence-sized chunks (`domain/TranslationChunks` via `NllbTranslator`): the native decoder caps one call's output and returns hitting the cap as a successful partial translation, so a whole paragraph in one call silently loses its tail

## Key files
### Root — entry + navigation
- com/vayunmathur/translate/MainActivity.kt
- com/vayunmathur/translate/Navigation.kt
- com/vayunmathur/translate/Route.kt
### data/ + domain/ — settings, languages, engine contract
- com/vayunmathur/translate/data/TranslateDatabase.kt — `TranslationRecord`/`TranslationDao` + `translateDbConfigs` for the BackupAgent
- com/vayunmathur/translate/data/TranslateRepository.kt
- com/vayunmathur/translate/data/TranslateSettings.kt
- com/vayunmathur/translate/domain/TranslationEngine.kt
- com/vayunmathur/translate/domain/TranslationChunks.kt
- com/vayunmathur/translate/domain/LanguageDetection.kt
- com/vayunmathur/translate/domain/Languages.kt
- com/vayunmathur/translate/domain/RecentLanguages.kt
### platform/ — ViewModel, NLLB, speech, TTS
- com/vayunmathur/translate/platform/AppBackupAgent.kt
- com/vayunmathur/translate/platform/TranslateViewModel.kt
- com/vayunmathur/translate/platform/TranslateUiContract.kt
- com/vayunmathur/translate/platform/TranslatorLoader.kt
- com/vayunmathur/translate/platform/NllbTranslator.kt
- com/vayunmathur/translate/platform/NllbModel.kt
- com/vayunmathur/translate/platform/SpeechRecognizerEngine.kt
- com/vayunmathur/translate/platform/TtsSpeaker.kt
### intents/ — assistant IPC
- com/vayunmathur/translate/intents/TranslateIntent.kt — headless `translate_text` provider (per-call `NllbTranslator`, closed after use)
- com/vayunmathur/translate/intents/TranslateContract.kt — validated contract (`validateTranslateQuery`, `capTranslateOutput`, `translateForAssistant` over `TranslationEngine`)
### ui/ — text, camera, image, picker
- com/vayunmathur/translate/ui/TextTranslateScreen.kt
- com/vayunmathur/translate/ui/TextTranslateOutputCard.kt
- com/vayunmathur/translate/ui/TextTranslatePage.kt
- com/vayunmathur/translate/ui/CameraTranslateScreen.kt
- com/vayunmathur/translate/ui/CameraPreviewLayer.kt
- com/vayunmathur/translate/ui/CameraOverlay.kt
- com/vayunmathur/translate/ui/CameraBinding.kt
- com/vayunmathur/translate/ui/CameraFrameUtils.kt
- com/vayunmathur/translate/ui/ImageTranslateScreen.kt
- com/vayunmathur/translate/ui/ImageTranslatePage.kt
- com/vayunmathur/translate/ui/ImagePicker.kt
- com/vayunmathur/translate/ui/LanguagePickerScreen.kt
- com/vayunmathur/translate/ui/LanguagePickerPage.kt
- screenshotTest `ui/MetadataPreviews.kt` — one deterministic capture per `Route` leaf (`1-text`, `2-text-listening`, `3-text-translating`, `4-language-picker`, `5-history`, `6-camera`, `7-image`); `Camera`/`Image` render the shared `CameraOverlay` slice over a fixed stage (no CameraX viewfinder or URI decode in Layoutlib)

## Verify (this module only)
```
./gradlew :translate:compileDevKotlin
./gradlew :translate:lint
./gradlew :translate:checkMetadata
```
