# AGENTS.md — things/ (':things')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `things/` + allowed shared modules. Do not root-scan.

_Install: ./install things (dev by default)._
- Gradle: :things / dir: things/
- Package roots present: data, intents, platform, ui
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:xr (otherwise BLE + Health Connect only)
- Metadata: metadata_data/things.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline BLE companion for smart water bottles (open-hardware MA-Bottle and WaterH) and BIA body-composition scales (open-hardware MA-Scale and Qingniu/Renpho). Totals sips, calculates body composition on-device, and syncs readings to Health Connect with no account or cloud.
**Key features:** Scan/pair/disconnect for bottles (`MA-Bottle-*`, WaterH) and scales (`MA-Scale-*`, Renpho/Qingniu), live telemetry + offline ring-buffer drain, on-device BIA body composition (`BodyComposition.kt`), Health Connect bridge, permissions-gated onboarding, responsive expanded-width layouts (`HomePage` 2-column grid when both devices are paired, side-by-side actions/cards on `DevicesPage` and `PermissionsPage`).
**Entry points:** `Route` (`Loading` resolves in place to `Home` once `DeviceController.hasLoaded` emits) → `MainActivity.kt` (`DeviceController.initAsync`) → `Navigation.kt` (`rememberLoadingNavBackStack` with `LoadingPage()` rendering `ui/ThingsLoadingScreen.kt`) → `ui/HomePage.kt` → `platform/DeviceController.kt` + `data/ThingsPrefs.kt` → `platform/BleManager.kt` & `platform/ScaleBleManager.kt`.
**Gotchas:** BLE behavior is device- and radio-state-dependent — test scan/pair/drop/reconnect on hardware, not the emulator. Open-hardware GATT protocols mirror `firmware/ma-scale/src/scale_protocol.h` and `firmware/ma-bottle/src/bottle_protocol.h`. Persisted preferences live in `"hydration"` SharedPreferences exclusively via `data/ThingsPrefs.kt`, which recovers per-key from type/enum corruption.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `AppPermissionsGate` and `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the things UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry + navigation
- com/vayunmathur/things/MainActivity.kt
- com/vayunmathur/things/Navigation.kt
- com/vayunmathur/things/Route.kt
### data/ — preferences persistence
- com/vayunmathur/things/data/ThingsPrefs.kt — sole owner of `"hydration"` SharedPreferences with per-key corruption recovery and logging
### intents/ — exported entry-point contracts
- com/vayunmathur/things/intents/PermissionsRationaleIntent.kt — validated intent contract for `PermissionsRationaleActivity` and `ViewPermissionUsageActivity`
### platform/ — BLE + device control
- com/vayunmathur/things/platform/BleManager.kt
- com/vayunmathur/things/platform/BottleBleProtocol.kt
- com/vayunmathur/things/platform/MaBottleProtocol.kt
- com/vayunmathur/things/platform/DeviceController.kt
- com/vayunmathur/things/platform/DeviceSessions.kt
- com/vayunmathur/things/platform/DeviceService.kt
- com/vayunmathur/things/platform/ScaleBleManager.kt
- com/vayunmathur/things/platform/ScaleBleConnection.kt
- com/vayunmathur/things/platform/ScaleBleMeasurement.kt
- com/vayunmathur/things/platform/ScaleBleProtocol.kt
- com/vayunmathur/things/platform/MaScaleProtocol.kt
- com/vayunmathur/things/platform/BodyComposition.kt
- com/vayunmathur/things/platform/HealthConnectHelper.kt
### ui/ — home, devices, permissions
- com/vayunmathur/things/ui/ThingsLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (home app bar, disabled devices action, scaffold refresh indicator, clean empty body)
- com/vayunmathur/things/ui/HomeEntry.kt + HomePage.kt + BottleStatusCard.kt + ScaleCard.kt
- com/vayunmathur/things/ui/DevicesEntry.kt + DevicesPage.kt
- com/vayunmathur/things/ui/dialogs/DevicePickerDialog.kt + BottlePickerEntry.kt + ScalePickerEntry.kt + ResetScaleConfirmDialog.kt (picker route entries with scan-cleanup disposal and stateless dialog content for `Route.BottlePickerDialog`/`ScalePickerDialog`/`ResetScaleConfirmDialog`)
- com/vayunmathur/things/ui/PermissionsPage.kt
- com/vayunmathur/things/ui/PermissionsRationaleActivity.kt — `MaActivity` presenting offline Health Connect rationale/usage copy from validated `PermissionsRationaleIntent`

## Verify (this module only)
```
./gradlew :things:compileDevKotlin
./gradlew :things:lint
./gradlew :things:lintVitalRelease
./gradlew :things:detekt
./gradlew :things:testDevUnitTest
```
