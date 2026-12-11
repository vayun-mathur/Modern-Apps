# AGENTS.md — setupwizard/ (':setupwizard')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `setupwizard/` + allowed shared modules. Do not root-scan.

_Install: ./install setupwizard (dev by default)._
- Gradle: :setupwizard / dir: setupwizard/
- Package roots present: intents, platform, ui
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:xr
- Metadata: metadata_data/setupwizard.md (present)
- Rust: no / screenshotTest: yes (Wifi and Security routes are exempted in Route.kt: handoff steps with no UI of their own)

## Overview
**Purpose:** First-run OS setup — language, Wi-Fi, time, location, lock, restore, bootloader warning; hands steps to owner apps, disables itself when done. Shorter secondary-user flow.
**Key features:** `platform/SetupFlow` step machine + `SetupViewModel` → welcome/gestures/location/migration/OEM-unlock/handoff/finish screens; `intents/SetupLaunchIntent` validates exported launches while ignoring untrusted caller extras; `SystemSetup` + `SetupIntents` delegate to owner apps (with `ACTION_RESTORE_BACKUP` pinned to `com.vayunmathur.backup`); `DebugFlags` overrides gated strictly on `SystemSetup.isOsDebuggable`. The navigation back stack is persisted per user in `Settings.Secure` (via `SystemSetup`, encoded/validated with length bounds by `SetupFlow`) and mirrored in `SavedStateHandle` alongside the bootloader countdown and SIM-locale-applied flag so rotation and process death resume cleanly. Screens adapt to tablet/foldable widths (`isMediumWidth()`/`isExpandedWidth()`/`isCompactHeight()`) inside `SetupScaffold`'s centered measure and expose TalkBack headings, radio/switch/checkbox roles, polite live regions, cleared decorative icon semantics, and >=48dp touch targets.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `platform/SetupFlow.kt` → `ui/WelcomeScreen.kt`.
**Gotchas:** Runs once and disables itself — testing needs the re-enable path (`DebugFlags`, honored only on debuggable OS builds); bootloader-warning copy is security-sensitive, don't soften it.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the setup wizard renders in a spatial panel; everywhere else it renders directly, unchanged. The setup-complete bail in `MainActivity.onCreateBeforeContent` and `onNewIntent` runs before any of this, so the flat phone flow is untouched.

## Key files
### Root — entry + navigation
- com/vayunmathur/setupwizard/MainActivity.kt
- com/vayunmathur/setupwizard/Navigation.kt
- com/vayunmathur/setupwizard/Route.kt
### intents/ — exported launch validation
- com/vayunmathur/setupwizard/intents/SetupLaunchIntent.kt
### platform/ — flow machine + delegation
- com/vayunmathur/setupwizard/platform/SetupFlow.kt
- com/vayunmathur/setupwizard/platform/SetupViewModel.kt
- com/vayunmathur/setupwizard/platform/SystemSetup.kt
- com/vayunmathur/setupwizard/platform/SetupIntents.kt
- com/vayunmathur/setupwizard/platform/DebugFlags.kt
### ui/ — setup steps
- com/vayunmathur/setupwizard/ui/WelcomeScreen.kt
- com/vayunmathur/setupwizard/ui/WelcomeStep.kt
- com/vayunmathur/setupwizard/ui/GesturesScreen.kt
- com/vayunmathur/setupwizard/ui/GesturesStep.kt
- com/vayunmathur/setupwizard/ui/LocationScreen.kt
- com/vayunmathur/setupwizard/ui/LocationStep.kt
- com/vayunmathur/setupwizard/ui/MigrationScreen.kt
- com/vayunmathur/setupwizard/ui/MigrationStep.kt
- com/vayunmathur/setupwizard/ui/OemUnlockScreen.kt
- com/vayunmathur/setupwizard/ui/OemUnlockStep.kt
- com/vayunmathur/setupwizard/ui/HandoffScreen.kt
- com/vayunmathur/setupwizard/ui/WifiStep.kt
- com/vayunmathur/setupwizard/ui/SecurityStep.kt
- com/vayunmathur/setupwizard/ui/FinishScreen.kt
- com/vayunmathur/setupwizard/ui/FinishStep.kt
- com/vayunmathur/setupwizard/ui/components/SetupCheckboxRow.kt
- com/vayunmathur/setupwizard/ui/dialogs/LanguagePickerDialog.kt (stateless content for the `Route.LanguagePickerDialog` route; the route is transient in the persisted stack — SetupFlow drops it on resume)

## Verify (this module only)
```
./gradlew :setupwizard:compileDevKotlin
./gradlew :setupwizard:lint :setupwizard:lintVitalRelease
./gradlew :setupwizard:detekt :setupwizard:ktlintCheck
./gradlew :setupwizard:testDevUnitTest
./gradlew :setupwizard:checkMetadata
```
