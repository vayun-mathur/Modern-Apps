# AGENTS.md — flashcards/ (':flashcards')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `flashcards/` + allowed shared modules. Do not root-scan.

_Install: ./install flashcards (dev by default)._
- Gradle: :flashcards / dir: flashcards/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt
- Deps: :library:room, :library:image, :library:xr
- Metadata: metadata_data/flashcards.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline spaced-repetition flashcards — Anki-style notes/templates/decks with FSRS scheduling, review reminders, deck file sharing, APKG import/export. 100% offline.
**Key features:** Note-type editor + templating (`TemplateEngine`, `HtmlConvert`), card generation, review sessions with grading, FSRS optimizer, stats/charts, TTS speaker (stopped on review screen dispose and shut down on ViewModel clear), media store (lazy dir creation on write, 25 MiB cap); reminders via `ReviewReminderWorker`.
**Adaptive layouts:** `TabbedPagerScaffold` moves bottom tabs to a `NavigationRail` on expanded windows; `MainNavigation` pairs `Route.Decks` (`ListPage` with `DeckDetailPlaceholder`) with `CardList`/`NoteEdit`/`NoteType*`/`Stats` (`ListDetailPage`) on medium/expanded screens; `DeckListScreen` switches to a multi-column adaptive grid (`adaptiveGridCells`) when rendered full-width on expanded windows and highlights the active deck in two-pane mode; `ReviewScreen`, `NoteListScreen`, `NoteEditScreen`, `NoteTypeListScreen`, `NoteTypeEditScreen`, and `SettingsScreen` constrain content via `DesktopMaxWidthContainer`; `StatsScreen` arranges charts in a two-column grid on expanded widths.
**Entry points:** `MainActivity.kt` → `ui/DeckListPage.kt` → `platform/FlashcardsViewModel.kt` → `data/FlashcardsRepository.kt` → `domain/Scheduler.kt` → `ui/ReviewPage.kt`.
**Gotchas:**
- Scheduling correctness (FSRS) is the product — scheduler changes need review-log-driven tests, not just UI checks
- APKG import/export must stay compatible with Anki's format — test round-trips, not just one direction; `ApkgImport` enforces ZIP-slip canonicalization plus input/entry/uncompressed/media size caps (`MAX_APKG_BYTES`, `MAX_UNZIPPED_TOTAL_BYTES`, `MAX_ZIP_ENTRIES`, `MAX_MEDIA_FILE_BYTES`)
- `res/xml/file_paths.xml` exposes only `cacheDir/shared_decks/` via `FileProvider` (never `filesDir` or raw `cacheDir`); external share intents route through `ExternalIntents.shareFile`
- Platform backup must never ship the raw SQLCipher DB: its passphrase is wrapped by a non-exportable KeyStore key, so a restored raw copy cannot be opened. The DB travels only via `platform/AppBackupAgent` + `SqlCipherDbCodec` (plaintext in the payload, re-encrypted under the new device's passphrase, minted by `flashcardsDbConfigs` when restore runs before first launch)

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the flashcards UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry
- com/vayunmathur/flashcards/MainActivity.kt
- com/vayunmathur/flashcards/Route.kt — `Loading` startup route plus decks/notes/review/stats destinations and dialog destinations (add/delete deck, custom study, move/tag/reset notes, delete note type, preset name, reminder time)
### data/ — notes, decks, review log (Room)
- com/vayunmathur/flashcards/data/FlashcardsDatabase.kt
- com/vayunmathur/flashcards/data/FlashcardsRepository.kt
- com/vayunmathur/flashcards/data/CardGenerator.kt
- com/vayunmathur/flashcards/data/Note.kt
- com/vayunmathur/flashcards/data/NoteType.kt
- com/vayunmathur/flashcards/data/NoteTypeField.kt
- com/vayunmathur/flashcards/data/Card.kt
- com/vayunmathur/flashcards/data/CardTemplate.kt
- com/vayunmathur/flashcards/data/Deck.kt
- com/vayunmathur/flashcards/data/ReviewLog.kt
### domain/ — scheduler, templating, CSV
- com/vayunmathur/flashcards/domain/Scheduler.kt
- com/vayunmathur/flashcards/domain/FsrsOptimizer.kt
- com/vayunmathur/flashcards/domain/ReviewSession.kt
- com/vayunmathur/flashcards/domain/TemplateEngine.kt
- com/vayunmathur/flashcards/domain/HtmlConvert.kt
- com/vayunmathur/flashcards/domain/DeckIo.kt
### platform/ — ViewModel, APKG, media, TTS, reminders, backup
- com/vayunmathur/flashcards/platform/FlashcardsViewModel.kt
- com/vayunmathur/flashcards/platform/FlashcardsViewModelHelper.kt
- com/vayunmathur/flashcards/platform/FlashcardsDeckOps.kt
- com/vayunmathur/flashcards/platform/FlashcardsNoteOps.kt
- com/vayunmathur/flashcards/platform/FlashcardsSettingsOps.kt
- com/vayunmathur/flashcards/platform/ApkgImport.kt
- com/vayunmathur/flashcards/platform/ApkgExport.kt
- com/vayunmathur/flashcards/platform/MediaStore.kt
- com/vayunmathur/flashcards/platform/TtsSpeaker.kt
- com/vayunmathur/flashcards/platform/ReviewReminderWorker.kt
- com/vayunmathur/flashcards/platform/AppBackupAgent.kt — platform backup agent: SQLCipher codec round-trip for the DB plus settings datastore and media dir; the raw encrypted DB and `secure_prefs` are excluded in `res/xml/data_extraction_rules.xml` (device transfer)
### ui/ — decks, notes, review, stats, settings
- com/vayunmathur/flashcards/ui/FlashcardsUiContract.kt
- com/vayunmathur/flashcards/ui/NoteTypeUiContract.kt
- com/vayunmathur/flashcards/ui/ReviewUiContract.kt
- com/vayunmathur/flashcards/ui/DeckDetailPlaceholder.kt — two-pane detail placeholder shown on medium/expanded windows before a deck is selected
- com/vayunmathur/flashcards/ui/DeckListPage.kt
- com/vayunmathur/flashcards/ui/DeckListScreen.kt
- com/vayunmathur/flashcards/ui/FlashcardsLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (app bar, add-deck FAB, scaffold refresh indicator, empty content area)
- com/vayunmathur/flashcards/ui/Navigation.kt — `rememberLoadingNavBackStack` startup `Route.Loading` (`LoadingPage()` + `TabbedPagerScaffold(loadingRoute = Route.Loading)` gated on `FlashcardsViewModel.hasLoaded`), tab stack, and `DialogPage()` entries
- com/vayunmathur/flashcards/ui/FlashcardsDialogEntries.kt — dialog route entries (perform the action, pop)
- com/vayunmathur/flashcards/ui/ReviewPage.kt
- com/vayunmathur/flashcards/ui/ReviewScreen.kt
- com/vayunmathur/flashcards/ui/ReviewGradeButtons.kt
- com/vayunmathur/flashcards/ui/StudyModeRow.kt
- com/vayunmathur/flashcards/ui/NoteListPage.kt
- com/vayunmathur/flashcards/ui/NoteListScreen.kt
- com/vayunmathur/flashcards/ui/NoteRowItem.kt
- com/vayunmathur/flashcards/ui/NoteEditPage.kt
- com/vayunmathur/flashcards/ui/NoteEditScreen.kt
- com/vayunmathur/flashcards/ui/NoteListFileHelpers.kt
- com/vayunmathur/flashcards/ui/ReorderableNoteList.kt
- com/vayunmathur/flashcards/ui/NoteTypeEditorPage.kt
- com/vayunmathur/flashcards/ui/NoteTypeListScreen.kt
- com/vayunmathur/flashcards/ui/NoteTypeEditPage.kt
- com/vayunmathur/flashcards/ui/NoteTypeEditScreen.kt
- com/vayunmathur/flashcards/ui/NoteTypeEditorSection.kt
- com/vayunmathur/flashcards/ui/TagFilterRow.kt
- com/vayunmathur/flashcards/ui/StatsPage.kt
- com/vayunmathur/flashcards/ui/StatsScreen.kt
- com/vayunmathur/flashcards/ui/FlashcardsCharts.kt
- com/vayunmathur/flashcards/ui/ReviewBarChart.kt
- com/vayunmathur/flashcards/ui/ReviewHeatmap.kt
- com/vayunmathur/flashcards/ui/MarkdownContent.kt
- com/vayunmathur/flashcards/ui/SettingsPage.kt
- com/vayunmathur/flashcards/ui/SettingsScreen.kt
### ui/dialogs/ — stateless dialog contents for the dialog routes
- com/vayunmathur/flashcards/ui/dialogs/AddDeckDialog.kt
- com/vayunmathur/flashcards/ui/dialogs/DeleteDeckDialog.kt
- com/vayunmathur/flashcards/ui/dialogs/CustomStudyDialog.kt
- com/vayunmathur/flashcards/ui/dialogs/MoveDeckDialog.kt
- com/vayunmathur/flashcards/ui/dialogs/TagDialog.kt
- com/vayunmathur/flashcards/ui/dialogs/ResetSchedulingDialog.kt
- com/vayunmathur/flashcards/ui/dialogs/DeleteNoteTypeDialog.kt
- com/vayunmathur/flashcards/ui/dialogs/PresetNameDialog.kt
- com/vayunmathur/flashcards/ui/dialogs/ReminderTimeDialog.kt

## Verify (this module only)
```
./gradlew :flashcards:compileDevKotlin
./gradlew :flashcards:lint
./gradlew :flashcards:checkMetadata
```
