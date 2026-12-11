# AGENTS.md — emergency/ (':emergency')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `emergency/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> emergency (release by default)._
- Gradle: :emergency / dir: emergency/
- Package roots present: ui, data, domain, platform, intents, service, notifications
- Entry files: MainActivity.kt, Route.kt, Navigation.kt + ui/SosScreen.kt (SosActivity stays separate; see Navigation.kt)
- Deps: :library:xr
- Metadata: metadata_data/emergency.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** OS emergency surfaces — lockscreen medical info (Health Connect allergies/conditions/meds), emergency contacts, SOS countdown with cancel + warning sound. 100% offline.
**Key features:** `data/EmergencyPrefs` (sole SharedPreferences owner with corruption recovery) → `data/EmergencyRepository` (info, contacts) → `platform/SosCoordinator` → `service/SosCountdownService` + `notifications/SosActionReceiver` → `notifications/SosNotifications`; `intents/EmergencyIntents` (validated IPC & lock-screen enforcement); gesture trigger provider + number lookup with override.
**Entry points:** `MainActivity.kt` → `Navigation.kt` (`rememberLoadingNavBackStack` with `LoadingPage()` rendering `ui/EmergencyLoadingScreen.kt` until `EmergencyViewModel.hasLoaded` emits, then `Route.ViewInfo` with `Route.EditInfo` deep-link extra when unlocked) + `ui/SosScreen.kt` SosActivity (`Route.Sos` host) → `platform/SosCoordinator.kt` → `service/SosCountdownService.kt` → `data/EmergencyRepository.kt`.
**Adaptive layouts, security, & privacy:**
- `ViewInfoScreen` and `EditInfoScreen` constrain single-column content to `DesktopContentMaxWidth` on medium windows and switch to balanced two-column layouts (`1040dp` max width) on expanded tablet/desktop windows; `SosScreen` centers content inside `DesktopMaxWidthContainer` (`560dp` max).
- While the keyguard is locked or the user is in direct-boot pre-unlock, `MainActivity`, `Navigation`, and `EmergencyIntents.resolveMainRoute` strictly force read-only `Route.ViewInfo` and never render `Route.EditInfo`.
- `android:allowBackup="false"` and deny-all `res/xml/data_extraction_rules.xml` keep medical info and emergency contacts off cloud backup and Android 12+ device-to-device transfer. Sensitive data classes redact private medical/PII fields in `toString()`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the emergency UI renders in a spatial panel; everywhere else it renders directly, unchanged. SosActivity and the other secondary activities are untouched.

**Gotchas:**
- SOS dials the real local emergency number — never trigger calls in tests, previews, or screenshots
- Lockscreen visibility is permission/signature-gated — verify on the OS build, not sideloaded

## Key files
### ui/ — SOS + info surfaces (the entries)
- com/vayunmathur/emergency/MainActivity.kt
- com/vayunmathur/emergency/Route.kt
- com/vayunmathur/emergency/Navigation.kt
- com/vayunmathur/emergency/ui/EmergencyLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (bar-less scaffold with refresh indicator and clean empty body)
- com/vayunmathur/emergency/ui/SosScreen.kt
- com/vayunmathur/emergency/ui/SosNavigation.kt
- com/vayunmathur/emergency/ui/ViewInfoScreen.kt
- com/vayunmathur/emergency/ui/EditInfoPage.kt
- com/vayunmathur/emergency/ui/EditInfoScreen.kt
- com/vayunmathur/emergency/ui/EditErrorRow.kt
- com/vayunmathur/emergency/ui/EmergencyContactEditorSection.kt
- com/vayunmathur/emergency/ui/OwnerAddressDialog.kt
- com/vayunmathur/emergency/ui/PermissionsRationaleActivity.kt
### intents/ — validated exported IPC contracts
- com/vayunmathur/emergency/intents/EmergencyIntents.kt — lock-screen route enforcement, SOS duration clamping, override sanitization, contacts URI authority checks
### data/ + domain/ — prefs, info, + FHIR parsing
- com/vayunmathur/emergency/data/EmergencyPrefs.kt — sole device-protected SharedPreferences owner with corruption recovery
- com/vayunmathur/emergency/data/EmergencyRepository.kt
- com/vayunmathur/emergency/data/EmergencyInfo.kt
- com/vayunmathur/emergency/data/ImportedMedical.kt
- com/vayunmathur/emergency/domain/FhirMedicalParse.kt
- com/vayunmathur/emergency/domain/OwnerPostalFormat.kt
### platform/ — coordinator, lookup, gesture
- com/vayunmathur/emergency/platform/SosCoordinator.kt
- com/vayunmathur/emergency/platform/EmergencyViewModel.kt
- com/vayunmathur/emergency/platform/EmergencyUiContract.kt
- com/vayunmathur/emergency/platform/EmergencyNumberLookup.kt
- com/vayunmathur/emergency/platform/GestureProvider.kt
- com/vayunmathur/emergency/platform/ContactReader.kt
- com/vayunmathur/emergency/platform/OwnerIdentityReader.kt
- com/vayunmathur/emergency/platform/HealthConnectMedical.kt
- com/vayunmathur/emergency/platform/SosSound.kt
- com/vayunmathur/emergency/platform/EmergencySearchIndexablesProvider.kt
### service/ + notifications/ — countdown pipeline
- com/vayunmathur/emergency/notifications/SosActionReceiver.kt
- com/vayunmathur/emergency/service/SosCountdownService.kt
- com/vayunmathur/emergency/notifications/SosNotifications.kt

## Verify (this module only)
```
./gradlew :emergency:compileDevKotlin :emergency:lint :emergency:lintVitalRelease :emergency:testDevUnitTest :emergency:detekt :emergency:ktlintCheck
```
