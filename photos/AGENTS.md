# AGENTS.md — photos/ (':photos')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `photos/` + allowed shared modules. Do not root-scan.

_Install: ./install photos (dev by default)._
- Gradle: :photos / dir: photos/
- Package roots present: ui, data, domain, platform, service, widget, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:map, :library:network (required by :library:map's renderer — its Rust core resolves `NativeHttpBridge` from the host classpath and will not start without it; also supplies the map's live online signal), :library:image, :library:ml, :library:room, :library:ink, :library:widgets, :library:biometric, :library:ocr, :library:downloadservice, :library:xr
- Metadata: metadata_data/photos.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** A photos app with a full non-destructive editor and on-device AI search — faces, text, and content all indexed locally. Internet only for basemap tiles behind the map view.
**Key features:**
- Gallery with adjustable grid, albums, people (on-device face grouping), map view, trash, and Simple + Advanced photo/video editors (`EditActivity`/`VideoEditActivity`, chosen via the viewer Edit dropdown)
- Photo editing: Simple mode (`SimpleEditPhotoPage`) puts rotate 90°, flip, direct crop toggle, reset, and save in the top bar with a filter preset strip and core sliders in the bottom bar; Advanced mode (`EditPhotoPage`) provides curves, HSL, levels, healing, liquify, layers, selective edits, undo/redo — edits stored as `data/*Data` docs, composited by `LayerCompositor`
- Video editing: Simple mode (`SimpleEditVideoPage`) puts rotate 90°, crop toggle, mute/unmute, reset, and save in the top bar with play/pause, visual thumbnail trim strip, dual-handle trim slider, and aspect quick-chips in the bottom bar; Advanced mode (`VideoEditPage`) adds playback speed (`0.5×–2.0×`), export resolution (`Original`/`1080p`/`720p`), fine `-0.1s`/`+0.1s` trim nudges, and color/filter sliders — both powered by Media3 Transformer offline `.mp4` export
- On-device search by content (CLIP), by text (OCR layout), and by person (face recognition + segmentation); biometric-locked secure folder with optional relock-on-exit
- Wallpaper/live-wallpaper, Glance home widget, motion-photo support, and background sync worker
**Architecture / data-flow:** `ui/` pages over `platform/` ViewModels (`GalleryViewModel`, `PhotoEditViewModel`, `VideoEditViewModel`, `PhotoMapViewModel`, `SecureFolderViewModel`) → `data/` Room (`PhotoDatabase`, `VaultDatabase`, `PhotosRepository`/`VaultRepository`) plus MediaStore indexing (`AlbumMediaStore`); ML (faces, CLIP, OCR, segmentation) runs on `:library:ml` with a Rust native bridge (`PhotosNative`). `onCreateBeforeContent`: widget previews + `ImageLoader.init`; `Content()` provides the column-count state behind a media-permissions gate into inline `Navigation()`.
**Entry points + reading order:** `Route` (`Loading` / `Gallery` / `PhotoPage` / `Map` / `People` / `Albums` / `Trash` / `SecureFolder` / `VaultViewer` / `Wallpaper`, inline) → `MainActivity.kt` → `Navigation.kt` (`rememberLoadingNavBackStack` starts on `Route.Loading` until `GalleryViewModel.hasLoaded` emits, or directly on `Route.PhotoPage` for `ACTION_VIEW`) → `ui/PhotosLoadingScreen.kt` → `ui/GalleryPage.kt` → `platform/GalleryViewModel.kt` → `data/PhotosRepository.kt`.
**Gotchas:**
- Re-tapping a photo replaces the viewer (`pushPhoto`/`setLast`) instead of stacking — don't `add()` photo routes or back steps through stale viewers
- `ACTION_VIEW` from another app (e.g. the camera) makes that one photo the stack root with no gallery beneath; in-app back handling must not swallow the system predictive-back gesture there
- `MaFragmentActivity` (not `MaActivity`) — biometric + fragment-hosting requirement
- Widget code is flat in `widget/` (widget + receiver in one file); ViewModels/ML/compositing live in `platform/`, pure helpers in `domain/`
- MediaStore sync writes already-known rows by column (`PhotoDao.updateSyncFields`), never as rebuilt-row upserts: the sync projection excludes the OCR/CLIP payload columns, so an upsert of a changed row would null its OCR text/geometry and CLIP embedding while leaving the scanned flags set
- Upgrades from app versions before v2.6.0 start with a fresh local database (supported upgrade floor: Photo DB v12 and Vault DB v1; Photo DB versions 1–11 open destructively, v12 onward migrates normally; Vault DB has no pre-floor versions)

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the phone root (the media-permissions gate into `Navigation`, including the persistent map host composed behind the nav display) in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the whole gallery renders in one spatial panel; everywhere else it renders directly, unchanged. The separate `EditActivity`/`VideoEditActivity`, the widget and the live-wallpaper service are not wrapped.

## Key files
### Root — entry + navigation
- com/vayunmathur/photos/MainActivity.kt — entry, pushPhoto, relock logic; inits `NetworkClient` (FIRST_PARTY) for the basemap tile bridge
- com/vayunmathur/photos/Route.kt — sealed `Route` incl. dialog destinations
- com/vayunmathur/photos/Navigation.kt — nav graph + dialog entries
### data/ — Room, preferences, + edit-document model
- com/vayunmathur/photos/data/PhotosPrefs.kt — single preferences owner (delegates to shared `DataStoreUtils` with corruption recovery and bounded column-count defaults)
- com/vayunmathur/photos/data/PhotosRepository.kt
- com/vayunmathur/photos/data/PhotoDatabase.kt
- com/vayunmathur/photos/data/Photo.kt
- com/vayunmathur/photos/data/VaultRepository.kt
- com/vayunmathur/photos/data/VaultDatabase.kt
- com/vayunmathur/photos/data/EditDocument.kt
- com/vayunmathur/photos/data/ImageAdjustments.kt
- com/vayunmathur/photos/data/FxAdjustments.kt
- com/vayunmathur/photos/data/MoreAdjustmentsData.kt
- com/vayunmathur/photos/data/LayerData.kt
- com/vayunmathur/photos/data/LayerBlendMode.kt
- com/vayunmathur/photos/data/CurvesData.kt
- com/vayunmathur/photos/data/LevelsData.kt
- com/vayunmathur/photos/data/HslData.kt
- com/vayunmathur/photos/data/ColorBalanceData.kt
- com/vayunmathur/photos/data/ChannelMixerData.kt
- com/vayunmathur/photos/data/BlackAndWhiteData.kt
- com/vayunmathur/photos/data/BlurData.kt
- com/vayunmathur/photos/data/SharpenData.kt
- com/vayunmathur/photos/data/NoiseData.kt
- com/vayunmathur/photos/data/HealingData.kt
- com/vayunmathur/photos/data/ContentAwareData.kt
- com/vayunmathur/photos/data/LiquifyData.kt
- com/vayunmathur/photos/data/DodgeBurnData.kt
- com/vayunmathur/photos/data/GradientMapData.kt
- com/vayunmathur/photos/data/StylizeData.kt
- com/vayunmathur/photos/data/PerspectiveData.kt
- com/vayunmathur/photos/data/SelectionData.kt
- com/vayunmathur/photos/data/SelectiveEditData.kt
- com/vayunmathur/photos/data/Drawing.kt
- com/vayunmathur/photos/data/PaintOpsData.kt
- com/vayunmathur/photos/data/SmudgeData.kt
- com/vayunmathur/photos/data/OcrLayout.kt
- com/vayunmathur/photos/data/FaceData.kt
- com/vayunmathur/photos/data/RedEyeData.kt
- com/vayunmathur/photos/data/VideoEditState.kt
- com/vayunmathur/photos/data/BitmapExtensions.kt
### domain/ — OCR, motion-photo and face-grouping logic (pure)
- com/vayunmathur/photos/domain/PhotoOcr.kt
- com/vayunmathur/photos/domain/PhotoMapFraming.kt — camera framing on the located photos for the map's first open
- com/vayunmathur/photos/domain/MotionPhotoXmp.kt — GCamera MicroVideo XMP parsing (clip length from EOF) for JPEG and AVIF motion photos
- com/vayunmathur/photos/domain/MotionPhotoViewer.kt — viewer media decision: a motion photo renders its still until its extracted clip is actually playing (plain videos always take the video branch)
- com/vayunmathur/photos/domain/AvifMotionPhoto.kt — ISOBMFF XMP-item parsing + trailer extraction for AVIF motion photos
- com/vayunmathur/photos/domain/FaceAlignment.kt — five-point ArcFace alignment
- com/vayunmathur/photos/domain/FaceQuality.kt — which faces may form people
- com/vayunmathur/photos/domain/FaceClustering.kt — batch average-linkage grouping
- com/vayunmathur/photos/domain/FaceClusterIdentity.kt — keeps person ids/names across regroups
- com/vayunmathur/photos/domain/FaceDragTarget.kt — pure hit-testing for drag-to-merge (inner centre zone) vs drag-to-reorder (outer edges and gaps) in the People grid
- com/vayunmathur/photos/domain/FaceGroupProjection.kt — pure lossless face-group merge planning, grouping and custom sort-order projection
- com/vayunmathur/photos/domain/AvifGainMap.kt — ISOBMFF `tmap` gain-map detection for AVIF Ultra HDR (box-level, works on a header prefix)
- com/vayunmathur/photos/domain/ImageDimensions.kt — JPEG SOF / AVIF primary-`ispe` header dimensions; the MediaStore sync derives a still's size from its file header when the MediaStore row reports 0, so a valid file never displays 0x0
- com/vayunmathur/photos/domain/GainMapPlayback.kt — HDR vs SDR viewer decision + linear-light gain-map reconstruction math
- com/vayunmathur/photos/domain/EditorLaunchMode.kt — Simple vs. Advanced editor launch-mode contract (`edit_mode` intent extra)
- com/vayunmathur/photos/domain/SimplePhotoEdit.kt — pure state, 8 curated filter presets, core sliders, rotation/flip/crop bounds, and reset logic for Simple Photo Edit
- com/vayunmathur/photos/domain/VideoEditMath.kt — pure video trim clamping, `-0.1s`/`+0.1s` fine nudges, aspect-ratio crop computation, rotation, playback speed clamping, and time/speed formatting
### intents/ — assistant IPC + exported media intent validation
- com/vayunmathur/photos/intents/MediaIntentContract.kt — validates exported `ACTION_VIEW` (`MainActivity`) and `ACTION_EDIT` (`EditActivity`/`VideoEditActivity`) intents: allows external `content://` URIs only, rejects `file://`/web/malformed schemes and self-authority `FileProvider` URIs
- com/vayunmathur/photos/intents/SearchPhotosIntent.kt — `photos_search_photos`: filtered (file-name/folder/date) metadata search over `PhotoDao.searchPhotoMetadata`; returns the matching count plus at most 10 hits (`library.intents.photos.PhotoHitData`: id, file name, taken date, dimensions, album, MIME). Never returns image bytes, thumbnails, URIs/paths, location, OCR text or embeddings; trashed items are excluded in SQL and the secure-folder vault is never opened. Guarded by the signature permission `com.vayunmathur.photos.permissions.ACCESS_PHOTOS`.
- com/vayunmathur/photos/intents/PhotosSearchContract.kt — provider-side validation/clamping (limit 1–10, text/date-range normalisation) and row→hit mapping
### widget/ — home widget
- com/vayunmathur/photos/widget/PhotoGlanceWidget.kt — includes `PhotoGlanceWidgetReceiver` (one widget, one file)
### platform/ — motion-photo
- com/vayunmathur/photos/platform/MotionPhotoVideo.kt
- com/vayunmathur/photos/platform/UltraHdrPlayback.kt — viewer Ultra HDR state: AVIF `tmap` header detection, HDR-display check, HDR window colour mode while an HDR photo is shown (SDR fallback unchanged)
### service/ — live wallpaper
- com/vayunmathur/photos/service/LiveWallpaperService.kt
### ui/ — gallery, albums, people, map
- com/vayunmathur/photos/ui/PhotosLoadingScreen.kt — stateless `Route.Loading` screen (search bar + bottom nav chrome with scaffold refresh indicator, no empty state)
- com/vayunmathur/photos/ui/GalleryPage.kt
- com/vayunmathur/photos/ui/GalleryScreen.kt
- com/vayunmathur/photos/ui/GalleryGrouping.kt
- com/vayunmathur/photos/ui/AlbumsPage.kt
- com/vayunmathur/photos/ui/AlbumsScreen.kt
- com/vayunmathur/photos/ui/AlbumDetailPage.kt
- com/vayunmathur/photos/ui/AlbumDetailScreen.kt
- com/vayunmathur/photos/ui/PeoplePage.kt
- com/vayunmathur/photos/ui/PeopleScreen.kt
- com/vayunmathur/photos/ui/PeopleGrid.kt — People grid tiles: drag onto another face to merge, drag past/between tiles to reorder, tap name to rename, overflow Ungroup menu on merged face groups only
- com/vayunmathur/photos/ui/PeopleGridDrag.kt — non-consuming long-press drag gesture and auto-scroll state for `PeopleGrid`
- com/vayunmathur/photos/ui/MapPage.kt — the Map route's overlay only (scaffold-free bottom bar + selected-cluster strip; a scaffold's full-size surface would absorb every gesture before it reaches the basemap below); the basemap is the persistent host below
- com/vayunmathur/photos/ui/PhotosMapHost.kt — the one persistent basemap (`PhotosMapState` + `PhotosMapHost`), composed by `Navigation.kt` behind a transparent-container `MainNavigation` from the first Map visit on, so tab switches never dispose its surface; `photosMapInputGate` on the host lets gestures through only while the Map route is on top and swallows them while covered; the camera frames on the located photos once on first open (`domain/PhotoMapFraming`)
- com/vayunmathur/photos/ui/TrashPage.kt
- com/vayunmathur/photos/ui/TrashScreen.kt — stateless trash grid (preview seam)
- com/vayunmathur/photos/ui/RememberAlbumMoveLauncher.kt — MANAGE_MEDIA + MediaStore write-request launcher for album dialog routes
- com/vayunmathur/photos/ui/VideoEditNavigation.kt — video-editor nav host incl. save dialog entry
### ui/dialogs/ — dialog route contents (stateless)
- com/vayunmathur/photos/ui/dialogs/AlbumNameDialog.kt
- com/vayunmathur/photos/ui/dialogs/AlbumPickerDialog.kt
- com/vayunmathur/photos/ui/dialogs/DeleteAlbumDialog.kt
- com/vayunmathur/photos/ui/dialogs/SecureFolderRelockDialog.kt
- com/vayunmathur/photos/ui/dialogs/SaveDialog.kt
- com/vayunmathur/photos/ui/ImageFit.kt
### ui/ — viewer + metadata
- com/vayunmathur/photos/ui/PhotoPage.kt
- com/vayunmathur/photos/ui/PhotoDetailView.kt
- com/vayunmathur/photos/ui/PhotoDetailSection.kt
- com/vayunmathur/photos/ui/PhotoDetailMedia.kt
- com/vayunmathur/photos/ui/PhotoMetadataCard.kt
- com/vayunmathur/photos/ui/PhotoFilmstrip.kt
- com/vayunmathur/photos/ui/PhotoViewerActions.kt
- com/vayunmathur/photos/ui/PhotoViewerWideLayout.kt
- com/vayunmathur/photos/ui/EditRoute.kt
- com/vayunmathur/photos/ui/EditActivity.kt
- com/vayunmathur/photos/ui/FaceBoxLayer.kt
- com/vayunmathur/photos/ui/OcrTextLayer.kt
- com/vayunmathur/photos/ui/PanoramaFlatView.kt
- com/vayunmathur/photos/ui/PanoramaSphereView.kt
### ui/ — editor panels + canvas
- com/vayunmathur/photos/ui/SimpleEditPhotoPage.kt — single-surface Simple photo editor (zero submenus)
- com/vayunmathur/photos/ui/SimpleEditPhotoControls.kt — filter preset strip + core slider pills + live slider
- com/vayunmathur/photos/ui/SimplePhotoCropOverlay.kt — direct axis-aligned interactive crop overlay with rule-of-thirds grid
- com/vayunmathur/photos/ui/EditPhotoPage.kt
- com/vayunmathur/photos/ui/EditPhotoEditorState.kt
- com/vayunmathur/photos/ui/EditPhotoModels.kt
- com/vayunmathur/photos/ui/EditPhotoModelHelpers.kt
- com/vayunmathur/photos/ui/EditPhotoCanvas.kt
- com/vayunmathur/photos/ui/EditPhotoPanels.kt
- com/vayunmathur/photos/ui/EditPhotoActivePanel.kt
- com/vayunmathur/photos/ui/EditPhotoAdjustPanels.kt
- com/vayunmathur/photos/ui/EditPhotoBrushPanels.kt
- com/vayunmathur/photos/ui/EditPhotoSelectionPanels.kt
- com/vayunmathur/photos/ui/EditPhotoBottomControls.kt
- com/vayunmathur/photos/ui/EditPhotoCropOverlay.kt
- com/vayunmathur/photos/ui/EditPhotoToolOverlays.kt
- com/vayunmathur/photos/ui/EditPhotoModeEffect.kt
- com/vayunmathur/photos/ui/EditPhotoTextDialog.kt
- com/vayunmathur/photos/ui/AdvancedPanels.kt
- com/vayunmathur/photos/ui/BlurPanel.kt
- com/vayunmathur/photos/ui/BlurOverlay.kt
- com/vayunmathur/photos/ui/CurvesPanel.kt
- com/vayunmathur/photos/ui/HslPanel.kt
- com/vayunmathur/photos/ui/HealingPanel.kt
- com/vayunmathur/photos/ui/HealingOverlay.kt
- com/vayunmathur/photos/ui/LayersPanel.kt
- com/vayunmathur/photos/ui/LayerRows.kt
- com/vayunmathur/photos/ui/MaskOverlay.kt
- com/vayunmathur/photos/ui/SelectiveEditPanel.kt
- com/vayunmathur/photos/ui/DrawingSettingsPage.kt
### ui/ — video editor + wallpaper + vault
- com/vayunmathur/photos/ui/VideoEditRoute.kt
- com/vayunmathur/photos/ui/VideoEditActivity.kt
- com/vayunmathur/photos/ui/SimpleEditVideoPage.kt — single-surface Simple video editor (zero submenus)
- com/vayunmathur/photos/ui/SimpleEditVideoControls.kt — play/pause, visual thumbnail trim strip, dual-handle trim slider, and aspect quick-chips
- com/vayunmathur/photos/ui/VideoEditPage.kt
- com/vayunmathur/photos/ui/VideoEditPanels.kt
- com/vayunmathur/photos/ui/VideoEditAdvancedPanels.kt — playback speed, export resolution, fine trim nudge rows, and shared aspect quick-chips
- com/vayunmathur/photos/ui/VideoEditPreview.kt
- com/vayunmathur/photos/ui/VideoEditCropOverlay.kt
- com/vayunmathur/photos/ui/VideoEditDialogs.kt
- com/vayunmathur/photos/ui/VideoPlayer.kt
- com/vayunmathur/photos/ui/WallpaperPage.kt
- com/vayunmathur/photos/ui/WallpaperPreview.kt
- com/vayunmathur/photos/ui/WallpaperControls.kt
- com/vayunmathur/photos/ui/SecureFolderPage.kt
- com/vayunmathur/photos/ui/VaultViewerPage.kt
- com/vayunmathur/photos/ui/VaultViewerScreen.kt
### platform/ — ViewModels, ML, compositing, sync
- com/vayunmathur/photos/platform/GalleryViewModel.kt
- com/vayunmathur/photos/platform/GalleryUiContract.kt
- com/vayunmathur/photos/platform/PhotoEditViewModel.kt
- com/vayunmathur/photos/platform/VideoEditViewModel.kt
- com/vayunmathur/photos/platform/PhotoMapViewModel.kt
- com/vayunmathur/photos/platform/SecureFolderViewModel.kt
- com/vayunmathur/photos/platform/SecureFolderManager.kt
- com/vayunmathur/photos/platform/LayerCompositor.kt
- com/vayunmathur/photos/domain/UndoRedoManager.kt
- com/vayunmathur/photos/platform/OverlayRendering.kt
- com/vayunmathur/photos/platform/FaceRecognizer.kt
- com/vayunmathur/photos/platform/FaceCropTransformation.kt
- com/vayunmathur/photos/platform/MlSegmentation.kt
- com/vayunmathur/photos/platform/ClipEmbedder.kt
- com/vayunmathur/photos/platform/ClipTokenizer.kt
- com/vayunmathur/photos/platform/ImageLoader.kt
- com/vayunmathur/photos/domain/PanoXmpParser.kt
- com/vayunmathur/photos/platform/PhotosNative.kt — Rust bridge
- com/vayunmathur/photos/platform/AlbumMediaStore.kt
- com/vayunmathur/photos/platform/SyncWorker.kt
- com/vayunmathur/photos/platform/SyncWorkerHelper.kt
- com/vayunmathur/photos/platform/LiveWallpaperLauncher.kt
- com/vayunmathur/photos/platform/WallpaperHelper.kt
- com/vayunmathur/photos/platform/AppBackupAgent.kt — platform backup agent: carries the photo database (file `passwords-db`, named by `PHOTO_DB_NAME` in `data/PhotoDatabase.kt` with its `photosDbConfigs`) through `SqlCipherDbCodec` plus the `datastore_default` file, so face/people metadata (person names, merged face groups, custom order, face/OCR/CLIP payloads) survives a restore re-encrypted under the new device's key. The raw SQLCipher file and `secure_prefs` never ship (non-exportable keystore wrapping); gallery photos are MediaStore content and stay out of the payload. The secure-folder vault (`vault-db` + `secure_vault`, keyed by the user's password) travels raw only on device transfer and through its own in-app password export, never in cloud backup. Extraction rules in `src/main/res/xml/data_extraction_rules.xml` govern device transfer and mirror these exclusions

## Verify (this module only)
```
./gradlew :photos:compileDevKotlin
./gradlew :photos:lint
./gradlew :photos:checkMetadata
```
