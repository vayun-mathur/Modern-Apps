# AGENTS.md — office/ (':office')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `office/` + allowed shared modules. Do not root-scan.

_Install: ./install office (release by default)._
- Gradle: :office / dir: office/
- Package roots present: `data`, `domain`, `intents`, `platform`, `sync`, `ui` (+ JNI-frozen `util/OfficeNative.kt`)
- Entry files: `MainActivity.kt`, `Route.kt` (`Route` sealed interface), `Navigation.kt`
- Deps: `:library:network`, `:library:e2ee-p2p`, `:library:xr`
- Metadata: `metadata_data/office.md` (present)
- Rust: yes / screenshotTest: yes

### Relay server (backend, outside this repo)
Host: `api.maproj.org` (Cloudflare FIRST_PARTY pins). Server checkout: `../location_share_server` (sibling of this repo root, `C:\Users\Vayun\Documents\code\location_share_server`). Live SSH: `ssh root@87.86.80.39`. Env template: `../location_share_server/.env.example` (copy to `.env`, never commit secrets). Full details: root `AGENTS.md` → "Backend server (outside this repo)".

## Overview
**Purpose:** Document viewer/editor for ODF (odt/ods/odp/odg) and Microsoft (docx/xlsx/pptx) files, with E2EE collaboration over a dumb relay. Internet only for collaboration.
**Key features:**
- Full ODF + OOXML importers (`data/odf/`), incl. Excel formulas, number formats, charts, diagrams, themes, and math (ODF/OMML→MathML), with ZIP/stream size bounds and XML entity-declaration rejection
- Editing across text, spreadsheets, and presentations with comments, change tracking, footnotes, headers/footers, and off-main-thread export/image I/O
- Native Rust formula engine + document CRDT (`util/OfficeNative.kt`, JNI-frozen); online collaboration is E2EE with no accounts — the relay only forwards ciphertext
- Opens files shared from other apps or `office://join` collaboration links through the validated contract in `intents/OfficeIntents.kt`
**Architecture / data-flow:** `ui/` document chrome and type-specific views over the `platform/OfficeViewModel*` family (split per surface: documents, text, sheet, slides, tables, sync A/B/C, export, tombstones) backed by `:library:ui`'s `OdfDocument` model; preferences live in `data/OfficePrefs.kt` with corruption recovery; sync goes through `sync/OfficeSync.kt` + `domain/DocumentTreeCrdt.kt` to the E2EE relay. `onCreateBeforeContent`: `NetworkClient.init(FIRST_PARTY)` → load settings → parse and validate launch intent via `OfficeIntents.parse`; `Content()` hosts `SpatialAppHost` + `Navigation` (`Loading` / `OfflineHome` / `OnlineHome` / `OfflineEditor` / `OnlineEditor` + dialog routes) and fires `initSync`.
**Entry points + reading order:** `Route` in `Route.kt` (`Loading` / `OfflineHome` / `OnlineHome` / `OfflineEditor(uri)` / `OnlineEditor(docId)` plus `DeleteOnlineDocumentDialog`, `GoToSlideDialog`, and `SlideshowDialog` dialog routes) → `intents/OfficeIntents.kt` → `MainActivity.kt` → `Navigation.kt` (`rememberLoadingNavBackStack` resolves `Route.Loading` to `Route.OfflineHome` once `OfficeViewModel.hasLoaded` flips true after `OfficeViewModel.loadInitialState()` hydrates online identity and cached online docs/requests from a single `DataStoreUtils.snapshot()` read and decodes cached JSON in parallel on `Dispatchers.Default`, preserving validated file-open `OfflineEditor` intents in `extra`; `OfficeTabs` keeps the tab bar visible via `loadingRoute = Route.Loading` and registers `OfficeLoadingScreen` with `LoadingPage()` + `officeDialogEntries`) → `ui/DocumentScreen.kt` → `ui/OfficeDocumentPane.kt`.
**Gotchas:**
- Display names must come from `OpenableColumns.DISPLAY_NAME`, not the URI path — `DocumentImporter` routes by extension and content URIs often have extensionless ids
- The document "paper" stays light in dark mode by design (`OfficeLightTheme`); dark mode inverts luminance via a color matrix, never the model colors
- `OfficeLightTheme` is public for `screenshotTest` — don't privatize it
- `office://join` links never enter the document-loading path (different scheme); `intents/OfficeIntents.kt` validates join identifiers and rejects `file://` URIs targeting app-private storage (outside `files/documents/`)
- `OfficePrefs` (`data/OfficePrefs.kt`) is the sole owner of `office_settings` and `office_recent` SharedPreferences and recovers from type/corruption errors with documented defaults
- `util/OfficeNative.kt` carries `// PACKAGE STRUCTURE EXCEPTION (JNI)` because its FQN is bound to Rust JNI symbols

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the office UI renders in a spatial panel; everywhere else it renders directly, unchanged. This module has no watch or TV routing, so no other entry point is affected.

## Key files
### Root — entry and routing
- `com/vayunmathur/office/MainActivity.kt` — activity lifecycle, `TrustBundle.FIRST_PARTY` init, validated intent dispatch
- `com/vayunmathur/office/Navigation.kt` — root navigation graph and file-picker integration
- `com/vayunmathur/office/Route.kt` — `Route` destinations incl. dialog routes
### intents/ — validated external IPC contract
- `com/vayunmathur/office/intents/OfficeIntents.kt` — validates `office://join` links and `ACTION_VIEW`/`ACTION_SEND` document URIs (scheme + private-storage boundary)
### data/ — preferences + ODF/OOXML import/export
- `com/vayunmathur/office/data/OfficePrefs.kt` — sole SharedPreferences owner (`office_settings`, `office_recent`) with corruption recovery
- `com/vayunmathur/office/data/odf/DocumentImporter.kt` — extension-routed entry with bounded stream reads
- `com/vayunmathur/office/data/odf/OdfParser*.kt` — ODF ZIP/flat parser (text, sheet, slides, inline, media, chart, styles, metadata, CSV, math)
- `com/vayunmathur/office/data/odf/OdfWriter.kt` — atomic ODF writer with bounded ZIP copy
- `com/vayunmathur/office/data/odf/Ooxml*.kt` — OOXML importer (docx, xlsx, pptx, charts, diagrams, themes, colors, metadata, bounded ZIP package, XXE-hardened XML parser)
- `com/vayunmathur/office/data/odf/ExcelFormula.kt`, `ExcelNumFmt.kt`, `OmmlToMathml.kt`
### domain/ & sync/ & util/
- `com/vayunmathur/office/domain/DocumentTreeCrdt.kt` — tree CRDT wrapper over native engine
- `com/vayunmathur/office/sync/OfficeSync.kt`, `OfficeSyncCrypto.kt` — E2EE relay HTTP/WebSocket sync
- `com/vayunmathur/office/util/OfficeNative.kt` — JNI-frozen Rust formula/CRDT bridge
### platform/ — ViewModels and document mutations
- `com/vayunmathur/office/platform/OfficeViewModel.kt` — core state, undo/redo, auto-save, settings delegation
- `com/vayunmathur/office/platform/OfficeViewModelDocuments.kt` — load/save/recent/new document operations
- `com/vayunmathur/office/platform/OfficeViewModelExport.kt` — off-main-thread text/binary exports and image reads
- `com/vayunmathur/office/platform/OfficeViewModel{Text,TextTables,Sheet,SheetFloating,Slides,Tables,Fields,Links,ImageOps,Tracked}.kt` — document-editing operations
- `com/vayunmathur/office/platform/OfficeViewModelSync{A,B,C}.kt`, `OfficeDocTombstones.kt` — E2EE sync, presence, membership, tombstones
### ui/ — home, online, editor shell, type views, dialogs
- `com/vayunmathur/office/ui/HomeScreen.kt`, `OfficeHomeScreens.kt`, `OnlineTab.kt`, `OfficeOnlineScreens.kt`, `OfficeLoadingScreen.kt`
- `com/vayunmathur/office/ui/DocumentScreen.kt`, `DocumentScreenShell.kt`, `DocumentScaffoldShell.kt`, `DocumentScaffoldBody.kt`, `DocumentScreenChrome.kt`, `OfficeDocumentState.kt`, `OfficeDocumentPane.kt`, `OfficeEditorWideLayout.kt`, `OfficeOutlinePane.kt`
- `com/vayunmathur/office/ui/OfficeDocumentMenuBar.kt`, `OfficeExportMenu.kt`, `OfficeInsertMenu.kt`, `OfficeDocumentFindBars.kt`, `OfficeDocumentLaunchers.kt`, `OfficeDocumentOverlays.kt`, `DocumentOverlaySections.kt`, `OfficeDocumentUtils.kt`, `OfficeDocumentKeys.kt`
- `com/vayunmathur/office/ui/OfficeBottomBar.kt`, `OfficeBottomBarHost.kt`, `OfficeTextFormat.kt`, `OfficeCellFormat.kt`
- `com/vayunmathur/office/ui/TextDocumentView.kt`, `ParagraphViews.kt`, `TableView.kt`, `SpreadsheetViews.kt`, `SpreadsheetSections.kt`, `SpreadsheetValues.kt`, `PresentationViews.kt`, `DrawingViews.kt`, `FloatingElementViews.kt`, `FloatingElementHandles.kt`, `OdfChartViews.kt`, `OdfImageView.kt`, `OdfImageViews.kt`, `FullScreenImage.kt`, `MathViews.kt`
- `com/vayunmathur/office/ui/OfficeDialogEntries.kt`, `ui/dialogs/{DeleteOnlineDocumentDialogContent,GoToSlideDialogContent,SlideshowDialogContent}.kt`, and editor dialogs (`AddBookmarkDialog`, `ChartEditorDialog`, `ColorPickerDialog`, `CommentDialog`, `FontSizePickerDialog`, `FootnoteDialog`, `HeaderFooterDialog`, `InsertHyperlinkDialog`, `InsertTableDialog`, `SettingsDialog`, `ShareOnlineDialog`, `SortDialog`, `SpecialCharsDialog`, `OfficeEnableOnlineDialog`, `OfficeShareMembers`, `Office*Overlays`)

## Verify (this module only)
```
./gradlew :office:compileDevKotlin :office:lint :office:lintVitalRelease :office:testDevUnitTest
```
