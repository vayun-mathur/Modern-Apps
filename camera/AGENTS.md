# AGENTS.md — camera/ (':camera')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `camera/` + allowed shared modules. Do not root-scan.

_Install: ./install camera (dev by default)._
- Gradle: :camera / dir: camera/
- Package roots present: ui, domain, platform, data, intents, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt (`Route.Camera` / `Route.Settings`), ui/WearMainActivity.kt
- Deps: :library:ml, :library:wearlink, :library:log, Wear Compose material
- Metadata: metadata_data/camera.md (present)
- Rust: yes / screenshotTest: yes (phone + large-tablet preview-rendered over a screenshot-only fake viewfinder scene)

## Overview
**Purpose:** The most featureful open-source camera app — usable as the system camera and from the lockscreen. 100% offline.
**Key features:**
- Photo + video capture on a direct Camera2 implementation (`platform/camera2/` driver, sessions, extension and high-speed sessions) with per-mode sessions: single, portrait, night, slo-mo, video
- Panorama stitching + night-burst alignment in the native Rust `camera_stitch` engine
- Photo-sphere capture: guide waypoints spaced from the active lens's measured FOV at 40% overlap (rows reach the poles, plus explicit zenith/nadir shots matched and drawn on pitch alone), heading/pitch from the fused rotation-vector sensor (gyro dead reckoning, then accelerometer+magnetometer, as fallbacks), stitch seeded with the HAL focal length, and output kept on the full 360×180 equirect canvas (never content-cropped like a flat panorama) whose GPano XMP describes that sphere (Google Photos renders it as a sphere)
- Portrait mode with on-device segmentation (MediaPipe selfie + MODNet matting on a Vulkan compute runtime, `.maml` assets)
- Offline open-palm selfie timer (`domain/PalmGestureStateMachine` + `platform/PalmGestureAnalyzer` backed by `:library:ml`'s `PalmDetector` running `palm_detection.maml` on Vulkan compute): throttled ~7 fps analysis in PHOTO/PORTRAIT modes when enabled, 0.5 s hold progress ring (`ui/PalmHoldOverlay`) feeding a one-shot 3-second countdown (`triggerPalmCountdown`) without modifying the user's manual timer setting
- 2D-only code scanning (QR, Aztec, DataMatrix, PDF417 — no 1D linear barcodes) via `platform/QrBarcodeScanner` backed by a multi-stage stylized QR pipeline (`domain/StylizedQrPreprocess` adaptive integral binarizer + dot-bridging morphological close + `domain/StylizedQrDetector` concentric-blob finder + 3x3 area-averaged grid sampler into ZXing's ISO 18004 Reed-Solomon decoder) and optional GPS geotagging written into EXIF
**Architecture / data-flow:** Single-screen `ui/CameraScreen` + `platform/CameraViewModel` over the `platform/camera2/` driver; `Camera2Session`, `Camera2ExtensionSession`, and `Camera2HighSpeedSession` share `Camera2DeviceCoordinator` (serialized close→`onClosed`→reopen handoff, generation-guarded callbacks, leak-free error-to-CLOSED recovery) and `StillDeliveryCoordinator` (output-tag-matched metadata + JPEG/JPEG_R byte pairing). `domain/` holds pure lens-selection, typed orientation (`DeviceOrientationAngle`, `DisplayRotation`, `SensorToUprightRotation` in `domain/CaptureRotation.kt`), and still-pipeline planning logic (`domain/still/StillModels.kt`). `platform/` holds capability queries, the single-pass crop+orient still-capture/save pipeline (`platform/still/StillPipeline.kt`), and the `RecordingPhase`-guarded video/slo-mo engine (`platform/Camera2VideoRecordingEngine.kt`, `platform/Camera2RecordingCore.kt`). Heavy work (stitch, night align, bokeh, tiled ISOBMFF AVIF container mux) goes through Rust JNI (`platform/StitchNative`), OS `MediaCodec` AV1 encodes AVIF image tiles, and stills land in SAF (with Android 14+ frozen-provider retry) or MediaStore via `StillPipeline.saveStill` + `data/MediaStoreSaver`. `MainActivity` validates cold and warm (`onNewIntent`) exported capture intents via `intents/CameraLaunchIntent` (`ACTION_IMAGE_CAPTURE`, `ACTION_VIDEO_CAPTURE` with external `content://` `EXTRA_OUTPUT` validation + `EXTRA_DURATION_LIMIT`, and `STILL_IMAGE_CAMERA_SECURE` lockscreen gating); `Content()` sits behind a camera+mic permission gate.
**Lens selection:** `platform/LensSelector.enumerateLenses` feeds `domain/LensDiscovery` with every top-level camera id plus each logical camera's `getPhysicalCameraIds()` sub-cameras (validated against their stream-configuration maps); the Camera2 preview always opens the facing's logical camera, so lens stops (sub-1x / tele included) are reached through the single continuous `ui/ZoomBar` row and pinch zoom, which apply the ratio to that session rather than opening a sub-camera id; live scrub/pinch moves go through `setZoomRatioLive` (no persistence, no lens sync), and only the committed final ratio (chip tap, scrub/pinch release, lens/Wear selection, via `setZoomRatio`) landing on a lens's nominal ratio syncs `selectedLens` to that lens (startup persistence + night-detection reset, via `syncSelectedLensToZoomStop`), while a ratio between stops leaves the selection alone.
**Entry points + reading order:** `MainActivity.kt` → `Route.kt` (`Route.Camera`/`Settings`) → `ui/CameraScreen.kt` → `platform/CameraViewModel.kt` → `platform/CameraSessions.kt` → `platform/PanoramaEngine.kt` / `NightCaptureEngine.kt`.

## One APK, two form factors (phone + watch)
This module is the single Camera APK for phones and watches: same
`applicationId = "com.vayunmathur.camera"` and signing on both. The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), declares optional hardware features (`camera`, `camera.autofocus`, `screen.portrait`, `touchscreen`, `microphone`, `location`, `location.gps`, `wifi`) not-required (a watch has no camera; the watch
experience is a remote viewfinder streamed from the phone), and
carries `com.google.android.wearable.standalone=false`; distribution
is sideload/F-Droid, not Play's watch channel, so the APK installs on
phones and watches alike. `platform/FormFactor.kt` reads
`PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the sole
launcher entry) forwards watches to `ui/WearMainActivity` before any
phone state (CameraViewModel, phone wear sync, permission gate) is
touched; phones get the camera UI. `MainActivity`'s forward is the
form-factor gate for activities: the phone-side
`platform/WearCameraSync` starts only on the phone path, and the
watch-side `sync/WearLinkBridge` is created only by
`ui/WearMainActivity` (`exported=false`, no launcher filter). Two
manifest broadcast receivers (both exported only under the Watch
conduit's signature permission) serve the phone path:
`sync/ConduitSyncTriggerReceiver` starts the sync so queued conduit
ops replay, and `sync/OpenOnPhoneReceiver` launches `MainActivity`
for a direct open-on-phone broadcast.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.camera.WearCameraProtocol`; the golden-JSON tests in this module pin the shared code's wire format.
- Mirrored state + thumbnail: conduit data items (`/camera/state`, `/camera/thumbnail`, phone -> watch); the state carries `phoneOpen` (`MainActivity` is started in the foreground, tracked via `onStart`/`onStop`) and the phone's current mode
- Control ops + live viewfinder: conduit messages (`/camera/op` watch -> phone, `/camera/preview-frame` phone -> watch); `OPEN_ON_PHONE` on `/camera/op` is the open-on-phone handoff (phone launches `MainActivity` unless already open), capture ops are executed by the phone in its current mode
- **Transport: Watch conduit client** — phone side `platform/WearCameraSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `camera`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; state + thumbnail republish on conduit `Connected`.

## Watch experience (in this module)
- `ui/WearMainActivity` (a `WearShellActivity`) routes `ui/WearRoute` over exactly two screens, driven by the mirrored `phoneOpen` state plus frame liveness via the pure `domain/WearWatchPresentation`: `OpenOnPhone` (one centred filled "Open in phone" button with the phone icon while the phone Camera app is not open) and `Viewfinder` (the streamed viewfinder, a compact Portrait/Photo/Video mode pill switched via horizontal swipe in `[PORTRAIT, PHOTO, VIDEO]` order — always starting in Photo on viewfinder entry unless already recording or capturing, disabled during recording/capture, leaving rightward swipes on Portrait and left-edge swipes unconsumed for Wear OS swipe-to-dismiss — and one small capture button, themed by the active mode via `wearCaptureButtonSpec`/`wearCaptureOp`; recording hides the mode pill and shows the stop theme). The viewfinder requires frames to actually arrive: `data/WearCameraStore` stamps the wait for the first frame and each frame's arrival, the preview request is retried while on `Viewfinder` in `STARTED` with no frame held, and `wearWatchScreen` falls back to `OpenOnPhone` when no live frame has arrived within `WEAR_VIEWFINDER_FRAME_TIMEOUT_MS` (while keeping `Viewfinder` active during recording so Stop is never dropped) — there is no resting waiting state. The watch camera remote never opens a local camera and offers no other controls. Mirrored truth is in-memory only in `data/WearCameraStore` (no offline copy: nothing is usable without the phone).
- Wire protocol (`WearCameraProtocol`, WCF1 preview frames) lives in `:library:wearlink` at `com.vayunmathur.library.wearlink.camera`; this module's `WearCameraProtocolTest` pins the golden JSON/frame bytes (including the watch store's stale-frame rules). Live viewfinder frames travel as `/camera/preview-frame` messages (never the bounded STREAM primitive); phone drops frames latest-only, watch drops stale sequences (a lower sequence with a newer frame timestamp is a restarted phone stream and is accepted) and clears the live frame when the link drops or streaming stops — a frozen frame is never shown as live.
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:camera:metadata` into `metadata_data/photos/camera/wear/`; phone/tablet shots keep their buckets.
**Gotchas:**
- Capture code lives in `platform/` (the Camera2 driver in `platform/camera2/`); there is no `util/` root in this module
- Camera2 session reopen after a surface destroy (background/resume, size change) is serialized in `platform/camera2/`: a session parks a reopen until the previous device's real `onClosed` (device `close()` only initiates HAL teardown), and `PreviewSurfaceBridge` forgets its pinned stream size on destroy so a new `SurfaceTexture` is re-pinned before configure. A device/configure failure tears the session down to CLOSED (capture session, every output and the device are closed, never leaked) so the next surface/lifecycle open on the same session can succeed; bind-failure latches for every preview engine are cleared on manual retry and on each lifecycle STARTED entry (`clearBindFailuresOnResume`), otherwise a latched failure would keep its own preview branch uncomposed and could never re-arm
- Listing screenshots are preview-rendered (`:camera:metadata`): Layoutlib can't open a camera, so `src/screenshotTest` draws the deterministic `FakeCameraPreview` scene behind the real top bar/grid/shutter/mode controls. `Route.Settings` is captured from the stateless `CameraSettingsContent` slice in `ui/SettingsPage.kt` with literal fixtures. The `screenshotFakePreview` parameter on `CameraScreen`/`CameraPreviewSurface` is the same seam in `main` — production-default null, never passed by `MainActivity`, so no fake frame can appear on device
- Volume keys act as the shutter, gated on the camera route being foreground; Esc/space covers desktop keyboards
- `.maml` model assets ship uncompressed (`noCompress`) — never compress them
- Capture rotation is one explicitly typed decision in `domain/CaptureRotation.kt` (`DeviceOrientationAngle` clockwise sensor angle -> `DisplayRotation` counter-clockwise physical quadrant -> `SensorToUprightRotation` clockwise pixel rotation), consumed by stills (`StillCapturePlanner`), analysis frames, night/pano/sphere, and video/slo-mo/Motion-Photo muxer hints. The activity is portrait-locked, so the window display rotation is always 0 and must never orient captures: the physical `DisplayRotation` comes from `OrientationEventListener` (`DeviceOrientationAngle.toStableDisplayRotation`, 10° boundary hysteresis — effective switch points 55/125, 145/215, 235/305, 325/35 — unknown angle holds last quadrant) and equals Compose's clockwise icon rotation (`iconRotation == displayRotation == (360 - orientationAngle) % 360`). Every still-capture entry snapshots the ViewModel's rotation synchronously at shutter time (`captureDisplayRotationSnapshot`) and threads that value explicitly through the session capture to `StillCapturePlanner`; the session's volatile rotation field is never re-read for a shot already pressed. Preview sizing/metering keep the window rotation. The live preview adds no rotation in its view layer: every preview surface (standard, night extension, slo-mo, recording) pins its stream size and `PreviewTransform.computeTextureAffine` through `PreviewSurfaceBridge.setPreviewStream`, so `ui/CameraPreviewSurface` never rotates the surface with the physical quadrant. Only the ZoomBar numbers and config-row icons rotate with that quadrant. Metadata convention: JPEG/JPEG_R keep sensor pixels + EXIF orientation (flip-carrying for mirrored raw front pixels), AVIF bakes rotation/mirror into pixels with EXIF Normal and no `irot`, MP4 carries only the muxer orientation hint, night/pano RGB outputs bake pixels upright. No DNG writer is wired (`DngMetadata` only assembles requirements)

## Key files
### Root — entry + navigation
- com/vayunmathur/camera/MainActivity.kt
- com/vayunmathur/camera/Route.kt
### intents/ — validated launch contracts
- com/vayunmathur/camera/intents/CameraLaunchIntent.kt — validates exported `ACTION_IMAGE_CAPTURE` / `ACTION_VIDEO_CAPTURE` `EXTRA_OUTPUT` URIs (external `content://` only) and `STILL_IMAGE_CAMERA_SECURE` lockscreen launches
### domain/ — pure lens-selection logic
- com/vayunmathur/camera/domain/LensModel.kt
- com/vayunmathur/camera/domain/LensDiscovery.kt — offered-lens computation over pure `LensCandidate`s: every session-configurable camera the HAL exposes (top-level ids plus logical cameras' physical sub-cameras) is offered; a physical ultra-wide is never dropped for overlapping the logical zoom range; on logical-only devices the logical camera's zoom-ratio range synthesizes the ultra-wide (sub-1x) and telephoto (2x) stops no camera id exposes, anchored to the logical id (`PhysicalLens.synthesizedFromZoomRange`)
- com/vayunmathur/camera/domain/LensSelectionLogic.kt
- com/vayunmathur/camera/domain/ArgbToI420Converter.kt — bulk ARGB→YUV 4:2:0 for the Motion Photo clip
- com/vayunmathur/camera/domain/MotionClipTiming.kt — per-frame clip PTS from actual ring-buffer capture timestamps (duration = captured span plus one interval; no uniform-rate clamp), consumed by `MotionPhotoEncoder`
- com/vayunmathur/camera/domain/MotionSaveQueue.kt — bound on Motion Photos still saving after the shutter
- com/vayunmathur/camera/domain/StillCaptureModePolicy.kt — ZSL vs MINIMIZE_LATENCY choice
- com/vayunmathur/camera/domain/CaptureRotation.kt — the one capture-rotation decision (sensor + physical display + facing) and EXIF convention
- com/vayunmathur/camera/domain/AnalysisRotation.kt — analysis-frame rotation (same formula as CaptureRotation)
- com/vayunmathur/camera/domain/PanoXmp.kt
- com/vayunmathur/camera/domain/SphereWaypoints.kt — FOV-derived photo-sphere waypoint layout + fused-orientation yaw/pitch math
- com/vayunmathur/camera/domain/MotionPhotoWriter.kt — GCamera XMP + assembly for both containers: JPEG (XMP injected, MP4 trailer) and AVIF (XMP item + MP4 trailer via the Rust mux); an AVIF still carries both a `tmap` gain map and a motion clip (gain-map encode first, motion mux appends the MP4 as the EOF trailer; JPEG_R Motion Photo bytes on any gain-map failure)
- com/vayunmathur/camera/domain/GainMapMath.kt — ISO 21496-1 gain-map params + encode/decode + linear Android `Gainmap` conversion math for AVIF Ultra HDR; `StillFormatRouting.stillSaveRoute` and `planStillPipeline` send Ultra HDR sources under AVIF to the `tmap` encoder (JPEG_R bytes on any gain-map failure)
- com/vayunmathur/camera/domain/ExifTimestamp.kt — EXIF 2.31 `OffsetTime*` (`±HH:MM`) and `DateTime*` formatting used by capture EXIF stamping so MediaScanner never infers a wrong timezone from a stale GPS fix
- com/vayunmathur/camera/domain/StillDimensions.kt — true still dimensions parsed from the image buffer (JPEG SOF, AVIF primary `ispe`, TIFF tags); every save path derives dimensions from the actual buffer so file metadata and MediaStore never record 0x0
- com/vayunmathur/camera/domain/StylizedQrPreprocess.kt — integral-image local adaptive binarizer, percentile contrast stretch, morphological dot-bridging + soft smoothing, 2x downscale, and center-crop helpers for stylized QR codes
- com/vayunmathur/camera/domain/StylizedQrDetector.kt — shape-invariant concentric-blob finder pattern localizer + 3x3 area-averaged affine grid sampler feeding ZXing's ISO 18004 Reed-Solomon decoder for circular/rounded/squircle finder eyes and center-logo QR codes
- com/vayunmathur/camera/domain/PalmGestureStateMachine.kt — pure 0.5 s open-palm hold-to-trigger state machine with 180 ms drop grace, spatial-jump rejection, and cooldown/busy suppression
- com/vayunmathur/camera/domain/ResolutionPolicy.kt — pure photo (`FULL`/`MEDIUM`/`SMALL`) and video (`UHD_4K`/`FHD_1080P`/`HD_720P`) resolution selection, megapixel formatting, low-MP option deduplication, and per-lens fallback without mutating saved preferences
### domain/still/ — pure still-pipeline models and planner
- com/vayunmathur/camera/domain/still/StillModels.kt — Android-free still pipeline types (`PixelOrientation`, `CameraAspectRatio`, `ColorAdjustments`, `CaptureCoordinates`, `StillSourceTag`, `CapturedStillMeta`, `StillProcessingSpec`, `StillSaveStage`) and deterministic `planStillPipeline(...)` decision function choosing between `PASS_THROUGH_JPEG`, `DECODED_PIPELINE`, and `ULTRA_HDR_AVIF`
### platform/ — capability queries
- com/vayunmathur/camera/platform/CameraCapabilities.kt
- com/vayunmathur/camera/platform/CameraResolutionCapabilities.kt — off-main Camera2 characteristics probe for back-lens JPEG sizes and device-wide 4K video support, plus recording tier resolution against per-lens PRIVATE sizes and codec caps
- com/vayunmathur/camera/platform/WearCameraSync.kt — phone conduit client node; mirrored state/thumbnail publish, op handling, preview streaming; wire protocol `com.vayunmathur.library.wearlink.camera.WearCameraProtocol` (WCF1 frames) in `:library:wearlink`; this module's `WearCameraProtocolTest` pins the golden JSON/frame bytes
- com/vayunmathur/camera/platform/LensSelector.kt
### ui/ — single screen + settings + panes
- com/vayunmathur/camera/ui/CameraScreen.kt
- com/vayunmathur/camera/ui/CameraScreenState.kt
- com/vayunmathur/camera/ui/CameraScreenKit.kt
- com/vayunmathur/camera/ui/CameraScreenEffects.kt
- com/vayunmathur/camera/ui/CameraPreviewBox.kt
- com/vayunmathur/camera/ui/CameraPreviewOverlays.kt
- com/vayunmathur/camera/ui/CaptureFlashOverlay.kt
- com/vayunmathur/camera/ui/ScreenFlashOverlay.kt — full-screen white + max-brightness overlay for front-camera screen flash
- com/vayunmathur/camera/ui/CameraOverlays.kt
- com/vayunmathur/camera/ui/QrActionCards.kt
- com/vayunmathur/camera/ui/CameraPanoramaOverlay.kt
- com/vayunmathur/camera/ui/CameraTopBar.kt
- com/vayunmathur/camera/ui/CameraBottomControls.kt
- com/vayunmathur/camera/ui/CameraShutterPane.kt
- com/vayunmathur/camera/ui/CameraShutterRow.kt
- com/vayunmathur/camera/ui/CameraModeBars.kt
- com/vayunmathur/camera/ui/CameraModesPane.kt
- com/vayunmathur/camera/ui/CameraSettingsBars.kt
- com/vayunmathur/camera/ui/CameraSettingsColumn.kt
- com/vayunmathur/camera/ui/CameraStatusIndicators.kt
- com/vayunmathur/camera/ui/CameraWideLayout.kt
- com/vayunmathur/camera/ui/ZoomBar.kt — the single zoom row (shown by default in `CameraSettingsColumn` when no setting pane is selected, hidden in zoom-locked panorama/photosphere; there is no zoom entry in the config row below it): continuous relative scrub (live via `setZoomRatioLive`, committed on release) + lens-stop chips, numbers rotating with device orientation. Scrub mapping is the pure `domain/ZoomScrub.kt` (log-scale, slop-compensated, monotonic across lens stops, chip set frozen mid-scrub)
- com/vayunmathur/camera/ui/SettingsPage.kt
- com/vayunmathur/camera/ui/CameraSaveLocationSettings.kt — Settings section displaying and updating the photo/video save folder
- com/vayunmathur/camera/ui/CameraResolutionSettings.kt — Settings dropdown pickers for Photo resolution (with dynamic per-tier MP labels and low-MP deduplication) and Video resolution (gating 4K on hardware support)
- com/vayunmathur/camera/ui/CameraPostProcessingSettings.kt
- com/vayunmathur/camera/ui/CameraPalmGestureSettings.kt — Settings toggle section for the offline palm-gesture 3-second photo timer
- com/vayunmathur/camera/ui/PalmGestureEffect.kt — lifecycle-managed `PalmGestureAnalyzer` tap host in PHOTO/PORTRAIT modes
- com/vayunmathur/camera/ui/PalmHoldOverlay.kt — circular progress ring and hold-steady badge shown while an open palm fills the 0.5 s hold
### platform/ — ViewModel, sessions, engines
- com/vayunmathur/camera/platform/CameraViewModel.kt
- com/vayunmathur/camera/platform/CameraViewModelActions.kt
- com/vayunmathur/camera/platform/CameraViewModelTypes.kt
- com/vayunmathur/camera/platform/BackCameraPolicy.kt — back-camera-only modes (PANORAMA/PHOTOSPHERE/SLOW_MO): entering one forces the back lens and the flip button is hidden inside one
- com/vayunmathur/camera/platform/CameraStartup.kt
- com/vayunmathur/camera/platform/GalleryThumbnailStore.kt — crash-proof SAF/MediaStore gallery thumbnail loader and privacy-safe 96x96 `cacheDir` thumbnail cache (`last_capture_thumb.jpg` + `last_capture_thumb.uri`), validating URI existence before serving cached thumbnails and clearing stale `lastCaptureUri` + cache when the underlying file vanishes
- com/vayunmathur/camera/platform/CameraSessions.kt
- com/vayunmathur/camera/platform/CaptureOrientation.kt — pushes the physical display rotation to live sessions
- com/vayunmathur/camera/platform/CameraSingleCapture.kt
- com/vayunmathur/camera/platform/CameraPhotoCapture.kt
- com/vayunmathur/camera/platform/CameraCaptureProcessing.kt
- com/vayunmathur/camera/platform/CameraVideoRecording.kt
- com/vayunmathur/camera/platform/Camera2VideoRecordingEngine.kt
- com/vayunmathur/camera/platform/Camera2SloMoGlue.kt
- com/vayunmathur/camera/platform/CameraManualControls.kt
- com/vayunmathur/camera/platform/CameraControls.kt
- com/vayunmathur/camera/platform/CameraNightMode.kt
- com/vayunmathur/camera/platform/CameraNightCapture.kt
- com/vayunmathur/camera/platform/NightCaptureEngine.kt
- com/vayunmathur/camera/platform/PanoramaEngine.kt
- com/vayunmathur/camera/platform/GpuStitcher.kt
- com/vayunmathur/camera/platform/StitchNative.kt — JNI bridge into `camera_stitch`
- com/vayunmathur/camera/platform/PortraitBokeh.kt
- com/vayunmathur/camera/platform/BokehAnalyzer.kt
- com/vayunmathur/camera/platform/PalmGestureAnalyzer.kt — throttled (~7 fps) Camera2 analysis tap running `:library:ml`'s `PalmDetector` on a dedicated background executor with lazy model load and upright/front-mirror orientation
- com/vayunmathur/camera/platform/PhotoAnalyzer.kt
- com/vayunmathur/camera/platform/MotionPhotoEncoder.kt
- com/vayunmathur/camera/platform/VideoProcessor.kt
- com/vayunmathur/camera/platform/CodecSupport.kt
- com/vayunmathur/camera/platform/GainMapExtractor.kt — extracts the HAL JPEG_R gain map (`Bitmap.gainmap`, API 34+) as a grayscale `GainMapFrame` for the AVIF `tmap` mux; OS `MediaCodec` AV1 encodes the base and gain-map tiles and Rust (`src/main/rust/src/avif_container.rs`, `avif_av1c.rs`, `avif_mux.rs`) packs the tiled ISOBMFF AVIF container with EXIF, `tmap`, and optional Motion Photo XMP+trailer
### platform/still/ — unified still processing and save sink
- com/vayunmathur/camera/platform/still/StillPipeline.kt — single cohesive `StillPipeline` owning sRGB-managed still decoding (`decodeSrgbBitmap`), single-pass `PixelOrientation.Sensor -> Upright` orientation baking, aspect crop, portrait bokeh, colour adjustments, `StillEncoder` encoding (OS JPEG with sRGB EXIF tag or OS `MediaCodec` AV1 + tiled AVIF container), unified EXIF/offset/fresh-GPS stamping, optional Motion Photo muxing, and `saveStill` (SAF with single 150ms retry on Android 14+ frozen `ExternalStorageProvider` errors + MediaScanner scan, or MediaStore with `DATE_TAKEN` and `WIDTH`/`HEIGHT`)
### platform/camera2/ — Camera2 driver
- com/vayunmathur/camera/platform/camera2/Camera2Driver.kt — `CaptureRequest` builders (`applyPreviewParams`, `applyStillParams`, `applyReprocessStillParams`): auto mode explicitly keeps `CONTROL_AWB_MODE_AUTO` and leaves `TONEMAP_MODE` / `NOISE_REDUCTION_MODE` / `EDGE_MODE` at HAL template defaults unless explicitly disabled by user toggle; reprocess requests preserve the input `TotalCaptureResult`'s 3A/color/tonemap metadata
- com/vayunmathur/camera/platform/camera2/Camera2SessionHandles.kt — real `CameraCaptureSession` and `CameraExtensionSession` handles including Camera2 AE precapture flash metering
- com/vayunmathur/camera/platform/camera2/Camera2DeviceCoordinator.kt — unified device lifecycle, close→`onClosed`→reopen serialization, error-to-CLOSED recovery, and `StillDeliveryCoordinator` metadata/JPEG pairing shared across all Camera2 sessions
- com/vayunmathur/camera/platform/camera2/Camera2Session.kt
- com/vayunmathur/camera/platform/camera2/Camera2SessionRingCapture.kt — hardware YUV-to-JPEG ZSL reprocessing when `supportsYuvRingReprocess` is true, falling back to hardware `TEMPLATE_STILL_CAPTURE` JPEG (never software `YuvImage` encoding of raw preview YUV frames) whenever reprocessing is unsupported or refused
- com/vayunmathur/camera/platform/camera2/Camera2ExtensionSession.kt
- com/vayunmathur/camera/platform/camera2/Camera2HighSpeedSession.kt
- com/vayunmathur/camera/platform/camera2/StillCapture.kt
- com/vayunmathur/camera/platform/camera2/StreamSelection.kt — deterministic Camera2 stream planning: still sizes (`JPEG`/`JPEG_R`) include `getHighResolutionOutputSizes` (kept out of preview/analysis/ring streams, with a standard-rate degrade rung) and prefer the sensor's native aspect ratio (active array or 4:3) over wider height-capped screen ratios; YUV ZSL rings are planned only when the lens advertises `supportsYuvRingReprocess`
### Watch experience (ui/ + data/ + sync/)
- com/vayunmathur/camera/ui/WearMainActivity.kt — watch entry (WearShellActivity)
- com/vayunmathur/camera/ui/WearRoute.kt, WearOpenOnPhoneScreen.kt, WearViewfinderScreen.kt
- com/vayunmathur/camera/domain/WearWatchPresentation.kt — pure two-screen state machine, Portrait/Photo/Video swipe-target + entry-to-Photo reset + optimistic mode state, and capture-button theme/op mapping
- com/vayunmathur/camera/sync/OpenOnPhoneReceiver.kt, ConduitSyncTriggerReceiver.kt — phone broadcast entries (open launch / sync wake)
- com/vayunmathur/camera/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
- com/vayunmathur/camera/data/WearCameraStore.kt — mirrored phone state + newest preview frame/thumbnail (in-memory only)
- com/vayunmathur/camera/sync/WearLinkBridge.kt — watch conduit client node; mirrored state/thumbnail receive, preview frames, op sends
### data/ — settings + saving
- com/vayunmathur/camera/data/MediaStoreSaver.kt
- com/vayunmathur/camera/data/CameraSettings.kt
- com/vayunmathur/camera/data/CameraSaveLocation.kt
- com/vayunmathur/camera/data/CameraSaveRouting.kt

## Verify (this module only)
```
./gradlew :camera:compileDevKotlin
./gradlew :camera:lint
./gradlew :camera:checkMetadata
```
