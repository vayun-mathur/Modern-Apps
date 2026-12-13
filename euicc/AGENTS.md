# AGENTS.md — euicc/ (':euicc')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `euicc/` + allowed shared modules. Do not root-scan.

_Install: ./install euicc (dev by default)._
- Gradle: :euicc / dir: euicc/
- Package roots present: ui, data, intents, platform, service, telephony
- Entry files: Route.kt, Navigation.kt + platform/LuiActivity.kt (LPA UI entry; no MainActivity)
- Deps: :library:aosp-stubs, :library:network, :library:xr
- Metadata: metadata_data/euicc.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Privileged eSIM manager (LPA) — list/enable/disable/delete/rename profiles, QR/activation-code downloads (SGP.22 ES9+), EID info, pending notifications. Protocol core in Rust; internet only for carrier downloads (`TrustBundle.ESIM` initialized in both `EuiccViewModel` and `EuiccManagerService.onCreate`).
**Key features:** `intents/EuiccIntentContract` validates exported `AddEsimActivity` universal/`lpa:` links, `LuiActivity` intents, and `EuiccManagerService` ICCID/nickname/code inputs; `ui/` home/download/detail/QR screens (two-pane `ListPage` + `EuiccDetailPlaceholder` and `DesktopMaxWidthContainer` / `isExpandedWidth()` wide-screen layouts) → `platform/EuiccViewModel` (with `SavedStateHandle` terminal download recovery) → `service/EuiccManagerService` → `telephony/EuiccChannelManager` → `EuiccNative` Rust bridge; carrier confirmations in `ui/download/`.
**Entry points:** `Route` → `Navigation.kt` → `platform/LuiActivity.kt` → `ui/EuiccLoadingScreen.kt` (`Route.Loading` via `rememberLoadingNavBackStack` until `EuiccViewModel.hasLoaded` flips true from the `data/EuiccSnapshotCache` disk snapshot on repeat launches or after the initial live eUICC profile query settles on first launch; live hardware APDU refresh runs in the background and updates both UI and cache) → `ui/EuiccHomeScreen.kt` → `platform/EuiccViewModel.kt` → `service/EuiccManagerService.kt`.
**Gotchas:** eUICC access is privileged hardware access — sideloaded builds can't manage profiles; profile deletion is destructive, gate it behind confirmation; `android:allowBackup="false"` and `data_extraction_rules.xml` exclude all app data from backups and device transfers.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). This module has no `MainActivity`: `platform/LuiActivity` — the main LPA UI entry the platform opens from Settings — wraps `Navigation` in `:library:xr`'s `SpatialAppHost`, so on headsets with spatial UI the eSIM UI renders in a spatial panel and everywhere else it renders directly, unchanged. `platform/AddEsimActivity` (the universal-link handoff) and the eUICC services carry no wrap.

## Key files
### Root — navigation + Rust bridge (no MainActivity)
- com/vayunmathur/euicc/Navigation.kt
- com/vayunmathur/euicc/Route.kt
- com/vayunmathur/euicc/EuiccNative.kt — SGP.22 Rust bridge
### data/ — profiles + notifications + startup cache
- com/vayunmathur/euicc/data/Profile.kt
- com/vayunmathur/euicc/data/EuiccInfo.kt
- com/vayunmathur/euicc/data/Notification.kt
- com/vayunmathur/euicc/data/EuiccSnapshotCache.kt — non-throwing atomic JSON cache in `cacheDir` (`euicc-snapshot-cache.json`) storing the last-known EID, `EuiccInfo`, profiles, and notifications with corruption recovery for stale-while-revalidate startup
### intents/ — exported IPC validation
- com/vayunmathur/euicc/intents/EuiccIntentContract.kt — validates `AddEsimActivity` universal/`lpa:` URIs, `LuiActivity` intents, and `EuiccManagerService` ICCID/nickname/activation-code inputs
### platform/ + telephony/ + service/ — LPA stack
- com/vayunmathur/euicc/platform/EuiccViewModel.kt
- com/vayunmathur/euicc/platform/LuiActivity.kt — LPA UI entry
- com/vayunmathur/euicc/platform/AddEsimActivity.kt — universal-link & `lpa:` deep-link entry
- com/vayunmathur/euicc/platform/DownloadState.kt
- com/vayunmathur/euicc/platform/QrCodeAnalyzer.kt — ZXing CameraX frame analyzer
- com/vayunmathur/euicc/telephony/EuiccChannelManager.kt
- com/vayunmathur/euicc/service/EuiccManagerService.kt
- com/vayunmathur/euicc/service/DownloadService.kt
### ui/ + ui/dialogs/ + ui/download/ — LPA screens
- com/vayunmathur/euicc/ui/EuiccLoadingScreen.kt — startup `Route.Loading` screen keeping the home app bar and disabled toolbar actions inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` over a clean empty body
- com/vayunmathur/euicc/ui/EuiccHomeScreen.kt
- com/vayunmathur/euicc/ui/EuiccDetailPlaceholder.kt — two-pane detail placeholder for medium/expanded windows
- com/vayunmathur/euicc/ui/EuiccNavigationEntries.kt — dialog and activation-flow Nav3 entry helpers
- com/vayunmathur/euicc/ui/AddSimScreen.kt
- com/vayunmathur/euicc/ui/ActivationCodeScreen.kt
- com/vayunmathur/euicc/ui/DownloadScreen.kt
- com/vayunmathur/euicc/ui/ProfileDetailScreen.kt
- com/vayunmathur/euicc/ui/DeviceInfoScreen.kt
- com/vayunmathur/euicc/ui/QrScannerScreen.kt
- com/vayunmathur/euicc/ui/dialogs/EidDialog.kt
- com/vayunmathur/euicc/ui/dialogs/RenameDialog.kt
- com/vayunmathur/euicc/ui/dialogs/EnableProfileDialog.kt — stateless enable confirmation (`Route.EnableProfileDialog`)
- com/vayunmathur/euicc/ui/dialogs/DisableProfileDialog.kt — stateless disable confirmation (`Route.DisableProfileDialog`)
- com/vayunmathur/euicc/ui/dialogs/EraseProfileDialog.kt — stateless erase confirmation (`Route.EraseProfileDialog`)
- com/vayunmathur/euicc/ui/download/ConfirmCarrierContent.kt
- com/vayunmathur/euicc/ui/download/ConfirmationCodeContent.kt
- com/vayunmathur/euicc/ui/download/InstallingContent.kt
- com/vayunmathur/euicc/ui/download/CompleteContent.kt
- com/vayunmathur/euicc/ui/download/FailedContent.kt

## Verify (this module only)
```
./gradlew :euicc:compileDevKotlin
./gradlew :euicc:lint
./gradlew :euicc:checkMetadata
```
