# AGENTS.md — measure/ (':measure')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `measure/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> measure (release by default)._
- Gradle: :measure / dir: measure/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:xr, CameraX + in-tree Rust `measure_cv` CV core (no third-party native CV; AR tracking only — no Play Services)
- Metadata: metadata_data/measure.md (present)
- Rust: `measure_cv` crate wired via rustNativeLib (corners/LK/essential JNI) / screenshotTest: yes

## Overview
**Purpose:** Offline measuring toolkit — compass, level, ruler + AR distance/area over a Rust visual-inertial tracker (features/LK/essential pose/triangulation/IMU scale). Real metres, no Play Services.
**Key features:** Per-tool pages (AR/compass/level/ruler/saved/settings) + diagnostics; `data/MeasurePrefs` as the sole DataStore preferences owner with corruption sanitization and cold-start hydration; `domain/` pure geometry (level math, tilt, polygons, units, AR flow/hit selection, VIO math); `platform/sensor/` IMU recording and gravity tilt; camera intrinsics; thread-safe Rust CV tracker in `platform/vio/` behind the `ArHitProvider` seam; adaptive two-pane wide-screen/landscape layouts for compass and level plus full-bleed capped-tick ruler and letterboxed lists/settings/diagnostics.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/ArMeasurePage.kt` → `platform/MeasureViewModel.kt` → `platform/vio/VioEngine.kt` over crate `measure_cv` (math in `domain/VioMath.kt`).
**Gotchas:** VIO needs device calibration + motion — test measuring by moving, not screenshots; intrinsics vary per device.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the measure UI renders in a spatial panel; everywhere else it renders directly, unchanged. This module has no watch or TV routing, so no other entry point is affected. On a headset the AR page additionally swaps its `ArHitProvider` to `platform/XrArHitProvider` (Jetpack XR planes/device pose/centre-ray raycast/world anchors via `:library:xr`'s `XrPerception`, gated on spatial UI capability): tracking quality, plane presence and reticle hits come from perception, placed points are fixed with runtime anchors, and the camera/`measure_cv` path never runs there. On phones the provider, availability checks and camera flow are exactly the Rust VIO path. XR anchors have no 2D panel projection yet, so the overlay draws no anchor screen points on headsets; distances are computed from the 3D anchor positions as on phones.

## Key files
### Root — entry + navigation
- com/vayunmathur/measure/MainActivity.kt
- com/vayunmathur/measure/Navigation.kt
- com/vayunmathur/measure/Route.kt
### data/ — preferences + saved measurements
- com/vayunmathur/measure/data/MeasurePrefs.kt — sole DataStore preferences owner with corruption recovery and cold-start hydration
- com/vayunmathur/measure/data/model/Models.kt
### domain/ — pure geometry + AR flow + VIO math
- com/vayunmathur/measure/domain/ArFlow.kt
- com/vayunmathur/measure/domain/ArHit.kt
- com/vayunmathur/measure/domain/MeasureMath.kt
- com/vayunmathur/measure/domain/VioMath.kt — pose chaining, triangulation, plane fit, IMU scale (pure, ground-truth tested)
- com/vayunmathur/measure/domain/LevelMath.kt
- com/vayunmathur/measure/domain/Tilt.kt
- com/vayunmathur/measure/domain/HeldOrientation.kt
- com/vayunmathur/measure/domain/Polygon.kt
- com/vayunmathur/measure/domain/Units.kt
### platform/ — ViewModel, intrinsics, IMU, VIO
- com/vayunmathur/measure/platform/MeasureViewModel.kt
- com/vayunmathur/measure/platform/MeasureSensorOps.kt
- com/vayunmathur/measure/platform/MeasureUiContract.kt
- com/vayunmathur/measure/platform/ArHitProvider.kt
- com/vayunmathur/measure/platform/XrArHitProvider.kt — XR `ArHitProvider` over `:library:xr` perception (planes/pose/raycast/anchors)
- com/vayunmathur/measure/platform/CameraIntrinsics.kt
- com/vayunmathur/measure/platform/sensor/ImuRecorder.kt
- com/vayunmathur/measure/platform/sensor/TiltSensor.kt
- com/vayunmathur/measure/platform/vio/VioEngine.kt
- com/vayunmathur/measure/platform/vio/MeasureCvNative.kt
- com/vayunmathur/measure/platform/vio/ImuIntegrator.kt
### ui/ + ui/components/ — tool pages
- com/vayunmathur/measure/ui/ArMeasurePage.kt
- com/vayunmathur/measure/ui/ArMeasureContent.kt
- com/vayunmathur/measure/ui/CompassPage.kt
- com/vayunmathur/measure/ui/CompassContent.kt
- com/vayunmathur/measure/ui/LevelPage.kt
- com/vayunmathur/measure/ui/LevelContent.kt
- com/vayunmathur/measure/ui/RulerPage.kt
- com/vayunmathur/measure/ui/RulerContent.kt
- com/vayunmathur/measure/ui/SavedMeasurementsPage.kt
- com/vayunmathur/measure/ui/SavedMeasurementsContent.kt
- com/vayunmathur/measure/ui/DiagnosticsPage.kt
- com/vayunmathur/measure/ui/DiagnosticsContent.kt
- com/vayunmathur/measure/ui/SettingsPage.kt
- com/vayunmathur/measure/ui/SettingsContent.kt
- com/vayunmathur/measure/ui/components/ArOverlay.kt
- com/vayunmathur/measure/ui/components/ArReadoutCard.kt
- com/vayunmathur/measure/ui/components/CompassDial.kt
- com/vayunmathur/measure/ui/components/LevelBubble.kt
- com/vayunmathur/measure/ui/components/MeasureBottomBar.kt
- com/vayunmathur/measure/ui/components/MeasureCamera.kt

## Verify (this module only)
```
./gradlew :measure:compileDevKotlin
./gradlew :measure:detekt
./gradlew :measure:lint :measure:lintVitalRelease
./gradlew :measure:testDevUnitTest
```
