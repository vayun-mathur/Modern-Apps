# AGENTS.md — setupwizard/ (':setupwizard')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `setupwizard/` + allowed shared modules. Do not root-scan.

_Install: ./install setupwizard (dev by default)._
- Gradle: :setupwizard / dir: setupwizard/
- Package roots present: ui, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:xr
- Metadata: metadata_data/setupwizard.md (present)
- Rust: no / screenshotTest: yes (Wifi and Security routes are exempted in Route.kt: handoff steps with no UI of their own)

## Overview
**Purpose:** First-run OS setup — language, Wi-Fi, time, location, lock, restore, bootloader warning; hands steps to owner apps, disables itself when done. Shorter secondary-user flow.
**Key features:** `platform/SetupFlow` step machine + `SetupViewModel` → welcome/gestures/location/migration/OEM-unlock/handoff/finish screens; `SystemSetup` + `SetupIntents` delegate to owner apps; `DebugFlags` for testing. The navigation back stack is persisted per user (`Settings.Secure` via `SystemSetup`, encoded by `SetupFlow`) and resumed on relaunch, so process death mid-setup continues at the current step; it is cleared when setup completes.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `platform/SetupFlow.kt` → `ui/WelcomeScreen.kt`.
**Gotchas:** Runs once and disables itself — testing needs the re-enable path (`DebugFlags`); bootloader-warning copy is security-sensitive, don't soften it.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the setup wizard renders in a spatial panel; everywhere else it renders directly, unchanged. The setup-complete bail in `MainActivity.onCreateBeforeContent` runs before any of this, so the flat phone flow is untouched.

## Key files
### Root — entry + navigation
- com/vayunmathur/setupwizard/MainActivity.kt
- com/vayunmathur/setupwizard/Navigation.kt
- com/vayunmathur/setupwizard/Route.kt
### platform/ — flow machine + delegation
- com/vayunmathur/setupwizard/platform/SetupFlow.kt
- com/vayunmathur/setupwizard/platform/SetupViewModel.kt
- com/vayunmathur/setupwizard/platform/SystemSetup.kt
- com/vayunmathur/setupwizard/platform/SetupIntents.kt
- com/vayunmathur/setupwizard/platform/DebugFlags.kt
### ui/ — setup steps
- com/vayunmathur/setupwizard/ui/WelcomeScreen.kt
- com/vayunmathur/setupwizard/ui/GesturesScreen.kt
- com/vayunmathur/setupwizard/ui/LocationScreen.kt
- com/vayunmathur/setupwizard/ui/MigrationScreen.kt
- com/vayunmathur/setupwizard/ui/OemUnlockScreen.kt
- com/vayunmathur/setupwizard/ui/HandoffScreen.kt
- com/vayunmathur/setupwizard/ui/FinishScreen.kt
- com/vayunmathur/setupwizard/ui/components/SetupCheckboxRow.kt
- com/vayunmathur/setupwizard/ui/dialogs/LanguagePickerDialog.kt (stateless content for the `Route.LanguagePickerDialog` route; the route is transient in the persisted stack — SetupFlow drops it on resume)

## Verify (this module only)
```
./gradlew :setupwizard:compileDevKotlin
./gradlew :setupwizard:lint
./gradlew :setupwizard:checkMetadata
```
