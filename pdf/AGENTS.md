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
- Full viewer: text search, text selection, form fields, outlines (modal drawer on compact/medium, permanent side pane on expanded windows), per-page scaled zoom state, annotations and direct in-place editing of baked-in `/Contents` text, images, vector paths, and Form XObjects with page-snapshot undo/redo (bottom bar on compact/medium, side panel on expanded windows), print/share via system chooser; external `ACTION_VIEW` intents reuse the single host task (`launchMode="singleTop"` + `onNewIntent`)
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
- Wire format is v14: the header appends a `u8 truncated` flag (v12, surfaced as an on-page banner when a primitive/operator cap cuts the page short), the Image arm carries a per-image `/Interpolate` byte decided in Rust (`image_should_interpolate` — bilevel art is never smoothed, contone and explicit `/Interpolate true` are) applied as `isFilterBitmap`, the Text arm appends `f32 angle` (v12, display-space baseline angle in degrees CCW from +x, so substitute-face glyphs and selection quads rotate with `/Rotate` and rotated text matrices), the Stroke arm appends `u8 strokeFlags` (v13: bit 0 = closed subpath for closed join, bit 1 = hairline `0 w` rendered at 1 device pixel regardless of zoom), and v14 adds exact Bezier `FillPath` (tag 15) and `StrokePath` (tag 16) carrying `PathOp` curves for curved fills, strokes, and embedded glyph outlines (including `skrifa`-hinted tricky TrueType fonts); bumping the wire version without writing the fields desyncs every later primitive
- Offline XFA (`/AcroForm /XFA`, `xfa*.rs`) parses single-stream and packet-array XDP XML (`quick-xml`), binds `<xfa:datasets>`, evaluates FormCalc, lays out dynamic XFA pages into standard `PageData` primitives, exposes interactive fields via `list_form_fields`, and writes edits back into `<xfa:datasets>`; `BrotliDecode` (`/BrotliDecode`/`/Br`) is supported via `brotli-decompressor`; `/PageLabels` flow from Rust through `PdfNative.listPageLabels` into `PdfPageScroller` and the viewer top bar
- Zoom scales the `Column` layout width directly (no doc-wide `graphicsLayer` upscale) with unbounded vertical measure constraints (`Constraints.Infinity`), so each visible page re-paints from primitives at the zoomed scale and trailing pages are never clamped by pre-decode height estimates; `transformable` restricts `canPan` to multi-touch while 1-finger vertical and zoomed horizontal `scrollable` modifiers supply fling physics
- Outline drawer intent is owned by `ui/PdfOutlineState` (saveable, explicit user action only) and drives the Material drawer state; width changes are layout only and never open or close it, and the wide layout's side pane is derived from the width class, not from drawer state
- Viewer chrome renders a transparent floating `TopAppBarOverlay` (`ui/SafePdfViewerTopBarOverlay.kt`) over full-bleed PDF content during reading and editing: the viewer reserves initial top content padding (`SafePdfScrollState.topPaddingPx` = status bar + `VIEWER_OVERLAY_TOP_BAR_HEIGHT`, shared with `PdfPageScroller`) so page 1 clears the floating controls at scroll 0 and glides underneath them while scrolling; on expanded windows the overlay bar floats over the viewer pane only while the permanent outline/edit side pane insets its heading below the status bar. While `state.searching` is true, `SafePdfViewerChrome` switches to `AppScaffold(search = ScaffoldSearch(...))` (keeping `pageViewer` alive via `movableContentOf`) with the case-sensitive (`Aa`) toggle and match navigation in the scaffold actions. Every `Route` leaf has a deterministic capture in `src/screenshotTest` (`<n>-<route-kebab>` in `MetadataPreviews`)
- Opening hands native a file descriptor (`SafePdfDocument.acquireDocumentFd` -> `PdfNative.openDocumentFd`): Rust dups it and streams into a bounded native `Vec<u8>` up to `MAX_PDF_BYTES` (200 MiB), so no whole-file copy exists in the Kotlin heap or across JNI and oversized or concurrently truncated files fail cleanly; that one attempt classifies Opened / NeedsPassword / Failed (incl. not-a-PDF). Providers without a descriptor fall back to spooling the stream to a cache file in chunks (O(chunk) memory) and opening its descriptor. Cut-and-glue appends take the same descriptor path (`appendPdfFd`). The byte[] native API remains for small in-memory documents and enforces the same 200 MiB native size guard. Redaction presence is probed lazily once editing starts, not at open
- Bundled Standard-14 substitute fonts (`assets/fonts/Liberation{Sans,Serif,Mono}-{Regular,Bold,Italic,BoldItalic}.ttf`, SIL OFL 1.1 in `assets/fonts/LICENSE.txt`) are loaded lazily and cached process-wide by `platform/PdfSubstituteFonts` (bound from `MainActivity`, `PdfViewModel`, `SafePdfPageCanvas`, `CutGlueContent`, and `TextSelectionLayer`). Both text drawing (`SafePdfDrawText`) and selection glyph measurement (`SafePdfSelectionGlyphs`) resolve through `resolvePdfTypeface` so OEM system font overrides never change PDF typography or desync selection quads, and genuine Bold/Italic TTFs never receive faux-bold or italic skew; system typefaces are used only as a fallback when assets are unavailable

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
- com/vayunmathur/pdf/ui/SafePdfViewerTopBarOverlay.kt — transparent `TopAppBarOverlay` floating over full-bleed PDF reading/editing content (navigation/outline, tonal `/PageLabels` pill, search, encrypt, undo/redo, redactions, edit toggle, save menu / share)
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
- com/vayunmathur/pdf/ui/SafePdfChoiceFormField.kt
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
- com/vayunmathur/pdf/ui/SafePdfContentEditOverlay.kt — direct in-place `/Contents` editing overlay (dashed outlines, drag-to-move, corner resize handles)
- com/vayunmathur/pdf/ui/SafePdfContentActionBar.kt — contextual action bar for selected baked text, image, path, or form objects
- com/vayunmathur/pdf/ui/SafePdfContentEditDialogs.kt — dialogs for editing baked text (content/size/color) and recoloring baked vector paths
- com/vayunmathur/pdf/ui/SafePdfContentEditActions.kt — snapshot-wrapped undo/redo mutation helpers for direct content edits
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
- com/vayunmathur/pdf/platform/PdfSubstituteFonts.kt — lazy thread-safe cache for bundled Liberation Standard-14 substitute TTFs in `assets/fonts/`
- com/vayunmathur/pdf/platform/SafePdfDocument.kt
- com/vayunmathur/pdf/platform/SafePdfDocumentEdits.kt
- com/vayunmathur/pdf/platform/SafePdfContentEdits.kt — `EditablePageObject` / `PageObjectKind` wire decoder and suspend wrappers for direct `/Contents` editing and page snapshots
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
