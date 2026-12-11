# AGENTS.md — pdf/ (':pdf')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `pdf/` + allowed shared modules. Do not root-scan.

_Install: ./install pdf (dev by default)._
- Gradle: :pdf / dir: pdf/
- Package roots present: ui, data, platform, intents, util
- Entry files: MainActivity.kt, Route.kt, Navigation.kt (Route host; see Navigation.kt)
- Deps: :library:image, :library:ocr, :library:xr
- Metadata: metadata_data/pdf.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** A simple open-source PDF viewer with capture and cut-and-glue assembly. No network permission at all — 100% offline.
**Key features:**
- Full viewer: text search, text selection, form fields, outlines (modal drawer on compact/medium, permanent side pane on expanded windows), zoom state, annotations (bottom bar on compact/medium, side panel on expanded windows), print/share via system chooser; several documents open as separate Recents entries
- Capture mode: photograph pages with auto-framing, crop, and compose them into a PDF; cut-and-glue screen for assembling pages
- Native Rust PDF engine (`PdfNative`) for parsing, rendering, and export
**Architecture / data-flow:** `MainActivity` validates incoming `ACTION_VIEW` intents through `intents/LaunchIntentContract` (rejecting unsupported schemes, app-owned authorities, and app-private `file://` paths) and hosts `Navigation.kt` (`Route.Loading/Home/Viewer/Capture/CapturePage/Crop/CutGlue`) over a single `platform/PdfViewModel` (which exposes `hasLoaded: StateFlow<Boolean>` after off-main `PdfStateStore` + `PdfNative` startup hydration and persists captured scan pages via `SavedStateHandle`) + `platform/PdfStateStore` (with corruption recovery and bounded entries), with `SafePdf*` platform wrappers around the Rust engine for document access, page rendering, and edits; capture flows through `data/CapturedImage` → `AutoFrameDetector` → `ComposePdfDocument` → `PdfExporter`. `onCreateBeforeContent` validates the launch intent URI; `Content()` starts on `Route.Loading` (with validated external VIEW intents stacked on top so they open immediately) and resolves to `Route.Home`.
**Entry points + reading order:** `MainActivity.kt` + `intents/LaunchIntentContract.kt` + `Route.kt` + `Navigation.kt` (`InitialScreen` → viewer/capture/cut-glue) → `ui/SafePdfViewerScreen.kt` → `platform/PdfViewModel.kt` → `platform/SafePdfDocument.kt` → `platform/SafePdfParser.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the PDF UI renders in a spatial panel; everywhere else it renders directly, unchanged.

**Gotchas:**
- Started-with-intent launches `finish()` on back instead of returning to the picker; in-app launches reset to the picker
- Document, frame, and edit code (`FrameGeometry`, `FrameImageOps`, `SafePdfDocumentEdits`, `SafePdfPrimitives`, the `SafePdf*` wrappers) is in `platform/`; `ui/` is `SafePdf*` + capture/crop/cut-glue screens; there is no `domain/` root
- `util/` holds only `PdfNative` (the Rust engine bridge) — don't add more files there; the capture model is in `data/`
- Search-index prewarm at open is page-count gated (`SafePdfDocument.MAX_PREWARM_PAGES`, 256): opening a document never eagerly interprets the whole book; larger documents build the same index lazily on first search
- Adobe YCCK (APP14 transform 2) CMYK JPEGs reach the Rust decoder with all four samples in inverted-ink polarity; the CMYK32 arm inverts all four before converting (transform 0 samples are already true ink)
- Wire format 2 carries raw rasters as little-endian ARGB *words* (`0xAARRGGBB`); Kotlin must read them as words (int-based Bitmap APIs), never `Bitmap.copyPixelsFromBuffer` — on a real device that reads ARGB_8888 memory as R,G,B,A bytes and swaps R/B (captured scans are FlateDecode, so they all hit this arm; JPEG pages pass through untouched), while Robolectric reads the buffer the other way and cannot catch the swap. The device round-trip is pinned in `PdfExporterDeviceTest.capturedPdfReopensWithFaithfulColours`
- Wire format is v11: the Image arm carries a per-image `/Interpolate` byte decided in Rust (`image_should_interpolate` — bilevel art is never smoothed, contone and explicit `/Interpolate true` are), and Kotlin applies it as `isFilterBitmap`; bumping the wire version without writing the byte desyncs every later primitive
- Outline drawer intent is owned by `ui/PdfOutlineState` (saveable, explicit user action only) and drives the Material drawer state; width changes are layout only and never open or close it, and the wide layout's side pane is derived from the width class, not from drawer state
- Viewer text search is declared through `SafePdfViewerChrome`'s `AppScaffold(search = ScaffoldSearch(...))` while `state.searching`; the case-sensitive (`Aa`) toggle and match navigation stay in the scaffold actions. Every `Route` leaf has a deterministic capture in `src/screenshotTest` (`<n>-<route-kebab>` in `MetadataPreviews`)
- Opening hands native a file descriptor (`SafePdfDocument.acquireDocumentFd` -> `PdfNative.openDocumentFd`): Rust dups and mmaps it, so no whole-file copy exists in the Kotlin heap or across JNI and file size alone never refuses an open; that one attempt classifies Opened / NeedsPassword / Failed (incl. not-a-PDF). Providers without a descriptor fall back to spooling the stream to a cache file in chunks (O(chunk) memory) and opening its descriptor. Cut-and-glue appends take the same descriptor path (`appendPdfFd`). The byte[] native API remains for small in-memory documents and keeps its own native size guard. Redaction presence is probed lazily once editing starts, not at open

## Key files
### Root — entry + navigation
- com/vayunmathur/pdf/MainActivity.kt — host, validated intent → Route.Viewer routing
- com/vayunmathur/pdf/Route.kt — Loading/Home/Viewer(uri)/Capture/CapturePage(index)/Crop(index)/CutGlue
- com/vayunmathur/pdf/Navigation.kt — `rememberLoadingNavBackStack` startup `Route.Loading` gated on `PdfViewModel.hasLoaded` (resolves to `Route.Home`, preserving external VIEW `Route.Viewer` intents above the root)
### intents/ — exported IPC validation
- com/vayunmathur/pdf/intents/LaunchIntentContract.kt — validates `ACTION_VIEW` intents and rejects disallowed schemes, app-owned authorities, and app-private/system `file://` URIs
### data/ — capture model
- com/vayunmathur/pdf/data/CapturedImage.kt
### ui/ — loading + viewer chrome + state
- com/vayunmathur/pdf/ui/PdfLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (`AppScaffold` with `isRefreshing = true`, `refreshEnabled = false`, and clean empty body)
- com/vayunmathur/pdf/ui/SafePdfViewerScreen.kt
- com/vayunmathur/pdf/ui/SafePdfViewerState.kt
- com/vayunmathur/pdf/ui/SafePdfViewerStateSaver.kt — saveable viewer UI state (search, tool/style, dialogs; excludes passwords)
- com/vayunmathur/pdf/ui/SafePdfViewerModels.kt
- com/vayunmathur/pdf/ui/SafePdfViewerChrome.kt
- com/vayunmathur/pdf/ui/SafePdfViewerLoad.kt
- com/vayunmathur/pdf/ui/SafePdfViewerDialogs.kt
- com/vayunmathur/pdf/ui/SafePdfPageViewer.kt
- com/vayunmathur/pdf/ui/PdfPageScroller.kt — draggable right-edge page-number scrubber; auto-hides after 1.5s of scroll inactivity and reappears while scrolling or dragging
- com/vayunmathur/pdf/ui/SafePdfPageCanvas.kt
- com/vayunmathur/pdf/ui/SafePdfPageItem.kt
- com/vayunmathur/pdf/ui/PdfViewerWideLayout.kt
- com/vayunmathur/pdf/ui/PdfOutlineDrawer.kt
- com/vayunmathur/pdf/ui/PdfOutlineState.kt
- com/vayunmathur/pdf/ui/SafePdfTextSelection.kt
- com/vayunmathur/pdf/ui/SafePdfFormFields.kt
### ui/ — safe-draw rendering kit
- com/vayunmathur/pdf/ui/SafePdfDrawContext.kt
- com/vayunmathur/pdf/ui/SafePdfDrawState.kt
- com/vayunmathur/pdf/ui/SafePdfDrawStrokes.kt
- com/vayunmathur/pdf/ui/SafePdfDrawFills.kt
- com/vayunmathur/pdf/ui/SafePdfDrawText.kt
- com/vayunmathur/pdf/ui/SafePdfDrawImages.kt
- com/vayunmathur/pdf/ui/SafePdfBlendModes.kt
- com/vayunmathur/pdf/ui/SafePdfSelectionGlyphs.kt
- com/vayunmathur/pdf/ui/SafePdfZoomState.kt
### ui/ — edit overlays + tooling
- com/vayunmathur/pdf/ui/SafePdfEditOverlay.kt
- com/vayunmathur/pdf/ui/SafePdfEditPreview.kt
- com/vayunmathur/pdf/ui/SafePdfEditToolbar.kt
- com/vayunmathur/pdf/ui/SafePdfNonEditOverlay.kt
- com/vayunmathur/pdf/ui/SafePdfToolMenus.kt
- com/vayunmathur/pdf/ui/SafePdfStyleDialog.kt
- com/vayunmathur/pdf/ui/SafePdfLaunchers.kt
### ui/ — capture + assembly screens
- com/vayunmathur/pdf/ui/CapturePdfScreen.kt
- com/vayunmathur/pdf/ui/CaptureThumbnailStrip.kt — reorderable capture thumbnail strip (bottom bar on compact/medium, side rail on expanded)
- com/vayunmathur/pdf/ui/CaptureContent.kt — stateless no-camera-permission capture landing (screenshot slice)
- com/vayunmathur/pdf/ui/CropScreen.kt
- com/vayunmathur/pdf/ui/CropScreenSection.kt
- com/vayunmathur/pdf/ui/CutGlueScreen.kt
- com/vayunmathur/pdf/ui/components/CameraPreview.kt
- com/vayunmathur/pdf/ui/components/SubcroppedImage.kt
### platform/ — ViewModel, engine wrappers, capture pipeline
- com/vayunmathur/pdf/platform/PdfViewModel.kt
- com/vayunmathur/pdf/platform/PdfStateStore.kt
- com/vayunmathur/pdf/platform/SafePdfDocument.kt
- com/vayunmathur/pdf/platform/SafePdfDocumentEdits.kt
- com/vayunmathur/pdf/platform/SafePdfParser.kt
- com/vayunmathur/pdf/platform/SafePdfModels.kt
- com/vayunmathur/pdf/platform/SafePdfPrimitives.kt
- com/vayunmathur/pdf/platform/SafePdfImages.kt
- com/vayunmathur/pdf/platform/SafePdfListings.kt
- com/vayunmathur/pdf/platform/AutoFrameDetector.kt
- com/vayunmathur/pdf/platform/FrameGeometry.kt
- com/vayunmathur/pdf/platform/FrameImageOps.kt
- com/vayunmathur/pdf/platform/ComposePdfDocument.kt
- com/vayunmathur/pdf/platform/PdfExporter.kt
### util/ — Rust engine bridge
- com/vayunmathur/pdf/util/PdfNative.kt — Rust engine bridge

## Verify (this module only)
```
./gradlew :pdf:compileDevKotlin
./gradlew :pdf:lint
./gradlew :pdf:checkMetadata
```
