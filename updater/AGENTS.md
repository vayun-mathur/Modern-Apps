# AGENTS.md — updater/ (':updater')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `updater/` + allowed shared modules. Do not root-scan.

_Install: ./install updater (dev by default)._
- Gradle: :updater / dir: updater/
- Package roots present: ui, domain, platform, service, notifications
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:work, :library:aosp-stubs, :library:xr
- Metadata: metadata_data/updater.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Verified A/B OTA system updates — background check/download/apply to the inactive slot, release-key signature verification, idle-only reboot. Internet only for update traffic; metered-gated.
**Key features:** `UpdateCheckWorker` polling → `UpdateChecker` → `OtaDownloader` (incremental plans) → `OtaInstaller`/`UpdateInstallService` → `IdleReboot`; `domain/` validates packages/metadata against the release key before anything is written.
**Entry points:** `Route` (`Loading` / `Home`) → `MainActivity.kt` → `Navigation.kt` (`rememberLoadingNavBackStack` holds on `Route.Loading` / `ui/UpdaterLoadingScreen.kt` until `UpdaterViewModel.hasLoaded` flips true after initial build + preference reads, then resolves in place to `Route.Home`) → `ui/UpdaterScreen.kt` → `platform/UpdateChecker.kt` → `domain/OtaPackageValidation.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the updater UI renders in a spatial panel; everywhere else it renders directly, unchanged. The install service, boot/reboot receivers and other secondary entry points are untouched.
**Gotchas:** Signature verification is the product — never weaken it for UX; failed updates must leave the device bootable (A/B invariant).

## Key files
### Root — entry + navigation
- com/vayunmathur/updater/MainActivity.kt
- com/vayunmathur/updater/Navigation.kt
- com/vayunmathur/updater/Route.kt
### domain/ — pure OTA validation (no Android)
- com/vayunmathur/updater/domain/OtaPackageValidation.kt
- com/vayunmathur/updater/domain/OtaPackageMetadata.kt
- com/vayunmathur/updater/domain/OtaArtifacts.kt
- com/vayunmathur/updater/domain/OtaDownloadPlan.kt
- com/vayunmathur/updater/domain/PayloadProperties.kt
- com/vayunmathur/updater/domain/UpdateMetadata.kt
- com/vayunmathur/updater/domain/UpdateComparison.kt
- com/vayunmathur/updater/domain/UpdateEngineOutcome.kt
- com/vayunmathur/updater/domain/AutoInstallPolicy.kt
### platform/ — check, download, install, reboot
- com/vayunmathur/updater/platform/UpdaterApplication.kt — WorkManager on-demand `Configuration.Provider` with a JobScheduler id range disjoint from `IdleReboot`
- com/vayunmathur/updater/platform/UpdateChecker.kt — HTTPS-only (no redirects), bounded single-line metadata fetch with safe device-segment checks
- com/vayunmathur/updater/platform/UpdateCheckWorker.kt
- com/vayunmathur/updater/platform/OtaDownloader.kt — HTTPS-only (no redirects), safe artifact-segment checks, resumable range download to `/data/ota_package/update.zip`
- com/vayunmathur/updater/platform/OtaInstaller.kt — IO-dispatched `RecoverySystem.verifyPackage` before metadata/property reads, canonical package path, care-map staging, and `UpdateEngine` apply
- com/vayunmathur/updater/platform/UpdaterViewModel.kt — loads running build on IO + DataStore preferences (recovering via `DataStoreUtils` corruption handler), preserves check failure across process death via `SavedStateHandle`, and surfaces preference persistence errors via `AppMessages`
- com/vayunmathur/updater/platform/UpdaterPreferences.kt
- com/vayunmathur/updater/platform/SystemBuild.kt
- com/vayunmathur/updater/platform/IdleReboot.kt
- com/vayunmathur/updater/platform/RebootReceiver.kt
- com/vayunmathur/updater/platform/UpdateBootReceiver.kt
### service/ + notifications/ — install service + status
- com/vayunmathur/updater/service/UpdateInstallService.kt
- com/vayunmathur/updater/notifications/UpdateNotifications.kt
### ui/ — updater surface
- com/vayunmathur/updater/ui/UpdaterLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (System update top bar, scaffold refresh indicator, TalkBack polite loading announcement, empty content area)
- com/vayunmathur/updater/ui/UpdaterScreen.kt — adaptive single-column (`DesktopMaxWidthContainer`) on compact/portrait windows and two-pane status + preferences layout on expanded/landscape-medium windows, with TalkBack headings, polite live regions on status/errors, and >=48dp touch targets

## Verify (this module only)
```
./gradlew :updater:compileDevKotlin
./gradlew :updater:lint
./gradlew :updater:checkMetadata
```
