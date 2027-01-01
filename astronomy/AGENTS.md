# AGENTS.md — astronomy/ (':astronomy')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `astronomy/` + allowed shared modules. Do not root-scan.

_Install: ./install astronomy (dev by default)._
- Gradle: :astronomy / dir: astronomy/
- Package roots present: ui, data, domain, platform, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:xr, CameraX, DataStore (bundled catalogs, Rust ephemeris)
- Metadata: metadata_data/astronomy.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Offline AR night-sky viewer — sensor-tracked sky map, camera passthrough, time scrubber, bundled star/planet/satellite catalogs, rise/set search, and offline satellite pass prediction. 100% offline.
**Key features:** `ui/SkyCanvas` + grid/art/satellite layers (constellation-art PNGs decoded off the main thread on `Dispatchers.IO`; above-horizon satellites drawn via `ui/DrawSatellites.kt` with sunlit/eclipsed distinction and glowing cyan 15-minute orbital arcs) over `domain/projection/` (stereographic) fed by `domain/engine/` calculators (solar/lunar/planetary/rise-set/time/satellite SGP4+SDP4+station-kept J2/J4 hybrid) with a Rust core (`domain/AstronomyNative`); catalogs in `data/` validated at build time by `scripts/` generators (`scripts/astronomy/update_satellites.py` refreshes `assets/catalog/satellites.json` at release time). The sky view pinches to zoom and drags to pan (`domain/projection/ViewTransform.kt`, FOV clamped to `ViewState` 10-120 degrees, shared with the Settings slider): while device orientation drives the center, pinch zoom changes only the field of view and never takes manual control (the Settings slider's `setFov` path behaves the same); a pan whose accumulated movement crosses the touch slop (`GesturePanGate` in `ViewTransform.kt`) takes manual control from the sensors, and a phone rotation of 45 degrees or more from the takeover orientation (`platform/ManualViewArbitration.kt`) hands the center back to the sensors (the zoomed FOV is kept); a pan taken while no sensor sample exists has no takeover orientation, so the first sample that later arrives hands the center back to the sensors. `SkyMapPage` pauses orientation sensors and the 1-second sky ticker on `ON_PAUSE` and disposal (`AstronomyViewModel.onLifecyclePause()`), and resumes them / re-attempts sensor registration on `ON_RESUME` and window-focus regain (`AstronomyViewModel.onLifecycleResume()`). On expanded windows (`>= 840dp`), selecting a celestial object docks a side info panel beside the sky map in `SkyMapScreen`. `AstronomyPrefs` is the sole `DataStoreUtils` owner (sanitizing corrupt/out-of-range values and hydrating asynchronously on cold start, including for `TonightIntent`), while `SavedStateHandle` + `rememberSaveable` preserve selected object, time-travel state, AR toggle, search query, and manual coordinate drafts across rotation and process death.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/SkyMapPage.kt` → `platform/AstronomyViewModel.kt` → `domain/engine/TimeEngine.kt`. Assistant entry: `intents/TonightIntent` (OpenAssistant `astronomy_get_tonight`) returns one capped tonight summary (Sun/Moon times, Moon phase, brightest visible planets) computed by the domain calculators; DTOs in `library/intents/astronomy/`, signature-permission gated.
**Gotchas:** Catalog data is generated (`scripts/` DB generators) — never hand-edit; sensor + location drive the sky, test with movement, not static.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost` inside the location-permission gate: on headsets with spatial UI the sky UI renders in a spatial panel; everywhere else it renders directly, unchanged. The camera AR background is capability-gated off on XR (`ui/SkyMapScreen` reads `XrCapabilities`): headsets expose no camera frames, so `CameraBackground` never composes there and the camera toggle is omitted; on phones the toggle and passthrough work exactly as before. The module declares `android.hardware.camera`/`camera.autofocus` as `required="false"`, so nothing in the merged manifest blocks headset installs. With 3D content enabled, `ui/SkySphere` additionally textures the current `VisibleSky` (equirectangular alt/az unwrap of the same objects the stereographic canvas draws) onto a sphere entity surrounding the user in `Subspace`; it composes nothing when `isContent3dEnabled` is false.

## Key files
### Root — entry + navigation
- com/vayunmathur/astronomy/MainActivity.kt
- com/vayunmathur/astronomy/Navigation.kt
- com/vayunmathur/astronomy/Route.kt
### data/ — bundled catalogs
- com/vayunmathur/astronomy/data/BuiltInSatellites.kt — minimal offline fallback TLEs for ISS, Tiangong, and Hubble
- com/vayunmathur/astronomy/data/CatalogRepository.kt
- com/vayunmathur/astronomy/data/model/Models.kt
### domain/ — ephemeris + projection (Rust core + Kotlin math)
- com/vayunmathur/astronomy/domain/AstronomyNative.kt — Rust bridge (batch RaDec->AltAz, batch projection, SGP4/SDP4 satellite propagation, track, pass prediction)
- com/vayunmathur/astronomy/domain/engine/TimeEngine.kt
- com/vayunmathur/astronomy/domain/engine/CoordinateTransforms.kt
- com/vayunmathur/astronomy/domain/engine/SolarCalculator.kt
- com/vayunmathur/astronomy/domain/engine/LunarCalculator.kt
- com/vayunmathur/astronomy/domain/engine/PlanetaryCalculator.kt
- com/vayunmathur/astronomy/domain/engine/RiseSetCalculator.kt
- com/vayunmathur/astronomy/domain/engine/SatellitePropagator.kt — TLE parser and Rust-backed SGP4/SDP4 + station-kept J2/J4 hybrid satellite propagator
- com/vayunmathur/astronomy/domain/projection/SkyProjection.kt
- com/vayunmathur/astronomy/domain/projection/StereographicProjection.kt
- com/vayunmathur/astronomy/domain/projection/ViewState.kt
- com/vayunmathur/astronomy/domain/projection/ViewTransform.kt — pinch-zoom-about-centroid and pan transforms over `ViewState`
### intents/ — assistant IPC
- com/vayunmathur/astronomy/intents/TonightIntent.kt — validated `TonightQuery` → capped `AstronomyTonightData` summary; explicit location pair or saved observer fallback
- com/vayunmathur/astronomy/intents/TonightSummary.kt — location validation + pure tonight-summary builder over the domain calculators
### platform/ — ViewModel, preferences, sky computation + location
- com/vayunmathur/astronomy/platform/AstronomyPrefs.kt — sole DataStore preferences owner with corruption sanitization and cold-start hydration
- com/vayunmathur/astronomy/platform/AstronomySkyComputation.kt — pure sky snapshot, trajectory, rise/set, search, and view-center helpers
- com/vayunmathur/astronomy/platform/AstronomyViewModel.kt
- com/vayunmathur/astronomy/platform/ManualViewArbitration.kt — manual-vs-sensor view arbitration (45-degree re-engagement)
- com/vayunmathur/astronomy/platform/AstronomyUiContract.kt
- com/vayunmathur/astronomy/platform/sensor/LocationProvider.kt
### ui/ — sky map + detail + search
- com/vayunmathur/astronomy/ui/SkyMapPage.kt
- com/vayunmathur/astronomy/ui/SkyMapScreen.kt — stateless sky map with expanded-width side info panel and AR camera toggle
- com/vayunmathur/astronomy/ui/SkySphere.kt — XR 3D sky sphere (Subspace surface textured from `VisibleSky`; composes nothing off XR)
- com/vayunmathur/astronomy/ui/SkyCanvas.kt
- com/vayunmathur/astronomy/ui/SkyCanvasGestures.kt — transform-gesture channels (zoom-only vs pan takeover) for `SkyCanvas`
- com/vayunmathur/astronomy/ui/DrawDeepSkyObjects.kt
- com/vayunmathur/astronomy/ui/DrawSatellites.kt — satellite icons, labels, sunlit/eclipsed styling, and cyan orbital arcs
- com/vayunmathur/astronomy/ui/SkyGrid.kt
- com/vayunmathur/astronomy/ui/SkyArt.kt
- com/vayunmathur/astronomy/ui/ObjectDetailPage.kt
- com/vayunmathur/astronomy/ui/ObjectDetailScreen.kt
- com/vayunmathur/astronomy/ui/SearchPage.kt
- com/vayunmathur/astronomy/ui/SearchScreen.kt
- com/vayunmathur/astronomy/ui/SettingsPage.kt
- com/vayunmathur/astronomy/ui/SettingsScreen.kt
- com/vayunmathur/astronomy/ui/components/CameraBackground.kt

## Verify (this module only)
```
./gradlew :astronomy:compileDevKotlin
./gradlew :astronomy:lint
./gradlew :astronomy:checkMetadata
```
