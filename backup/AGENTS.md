# AGENTS.md — backup/ (':backup')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `backup/` + allowed shared modules. Do not root-scan.

_Install: ./install backup (dev by default)._
- Gradle: :backup / dir: backup/
- Package roots present: ui, data, domain, platform, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:aosp-stubs, :library:network, :library:work, :library:biometric, :library:e2ee-p2p, :library:xr
- Metadata: metadata_data/backup.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Privileged encrypted backup app for data, apps, and media. THE reference module — satisfies every repo rule; copy its layout for new apps.
**Key features:**
- AES-256-GCM E2EE keyed by a 12-word BIP-39 recovery code; restore from the code alone, no account
- SAF folder backend (internal/USB/SD) + WebDAV/Nextcloud remote backend behind one `BackupBackend` interface
- Scheduled encrypted photo/video/audio backup; system app-data transport on platform-signed installs
**Architecture / data-flow:** `ui/` loading/onboarding→dashboard → `platform/BackupViewModel` → `data/backend/` (`BackendFactory` picks `SafBackend`/`WebDavBackend`, `BackupRepository` orchestrates) with `domain/crypto/` pure (Bip39/Crypto) and keys in `platform/crypto/KeyManager`; `platform/FileBackupWorker` runs schedules, `service/ConfigurableBackupTransport` exposes the system transport. `Navigation`: starts on `Route.Loading` (`BackupLoadingScreen`) via `rememberLoadingNavBackStack` until `BackupViewModel` finishes loading keystore and DataStore config (`hasLoaded`), then resolves in place to `Route.Dashboard` or `Route.Onboarding` based on `onboarded`; `reset()` not `add()` (no back-navigation to onboarding); SAF folder picker + persistable URI perms owned at `Navigation` level since both screens use it. `BackupViewModel` probes `KeyManager.hasMasterKey()` and reads initial `BackupConfig.settings` in parallel before flipping `hasLoaded`, then warms up `Bip39` off the critical path in the background only when no master key is present.
**Entry points + reading order:** `Route` (`Loading` / `Onboarding` / `Dashboard`) → `MainActivity.kt` → `Navigation.kt` → `platform/BackupViewModel.kt` → `data/backend/BackendFactory.kt` + `BackupBackend.kt`.
**Gotchas:**
- Onboarding ends when the ViewModel has key + destination, not via navigation — the stack follows the flag
- Media-permission grant funnels straight into `backupFilesNow()`
- Internet is used only for WebDAV remotes (`TrustBundle.SYSTEM`, initialized in `MainActivity.onCreateBeforeContent()` and `BackendFactory.create()` for headless workers/transport); everything else is offline
- `android:allowBackup="false"` and exclude-all `data_extraction_rules.xml`: Backup restores solely from the 12-word BIP-39 recovery code and never exports keystore prefs, WebDAV credentials, or decrypted `BackupRestore/` files
- `ConfigurableBackupTransport` bridges synchronous Binder framework callbacks to suspend storage/DataStore calls through a single `runTransportBlocking` helper on `Dispatchers.IO`
- `OnboardingScreen` and `DashboardScreen` switch to a two-column layout on `Expanded` widths (`isExpandedWidth()`) with `movableContentOf` panes and `rememberSaveable` / `SavedStateHandle` form persistence so inputs survive live fold/unfold, rotation, and process death
- SAF blob writes are staged to a hidden `.tmp-` sibling and committed by rename (copy fallback when a provider cannot rename); a failed writer leaves the previous blob intact, and staging names never appear in `list()`

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the backup UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Why this is the reference (copy this, not others)
**Copy-this checklist:**
- `data/backend/BackupBackend` interface + `BackendFactory` + one impl per destination (SAF / WebDAV) — new destinations add a file, not a refactor
- Pure `domain/crypto/` (Bip39, Crypto) with zero Android imports; platform key custody isolated in `platform/crypto/KeyManager`
- `platform/` worker + ViewModel split: `FileBackupWorker` schedules/runs, `BackupViewModel` holds UI state — never mixed
- Onboarding-gated `Navigation` with the why-comments intact (`reset()` vs `add()`, picker ownership at `Navigation` level)
- Closed package roots (`ui data domain platform service`), one public `@Composable` per file
**Anti-patterns avoided here (seen elsewhere):**
- No `util/` dumping ground — helpers live in the package they serve
- No backend `when`-branches scattered through UI — all behind the interface
- No navigation back to onboarding; no picker duplicated per screen

## Key files
### Root — entry + navigation
- com/vayunmathur/backup/MainActivity.kt
- com/vayunmathur/backup/Navigation.kt — onboarding gate + picker ownership (read the comments)
- com/vayunmathur/backup/Route.kt
### data/ — backends, repo, file backup
- com/vayunmathur/backup/data/BackupConfig.kt
- com/vayunmathur/backup/data/backend/BackupBackend.kt — the interface to copy
- com/vayunmathur/backup/data/backend/BackendFactory.kt
- com/vayunmathur/backup/data/backend/BackupRepository.kt
- com/vayunmathur/backup/data/backend/SafBackend.kt
- com/vayunmathur/backup/data/backend/WebDavBackend.kt
- com/vayunmathur/backup/data/files/FileBackupManager.kt
- com/vayunmathur/backup/data/files/FileMetadata.kt
### domain/ — pure crypto (no Android)
- com/vayunmathur/backup/domain/crypto/Bip39.kt
- com/vayunmathur/backup/domain/crypto/Crypto.kt
### platform/ — ViewModel, worker, key custody
- com/vayunmathur/backup/platform/BackupViewModel.kt
- com/vayunmathur/backup/platform/FileBackupWorker.kt
- com/vayunmathur/backup/platform/crypto/KeyManager.kt
### service/ — system backup transport
- com/vayunmathur/backup/service/ConfigurableBackupTransport.kt
- com/vayunmathur/backup/service/ConfigurableBackupTransportService.kt
### ui/ — loading, onboarding, dashboard
- com/vayunmathur/backup/ui/BackupLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (home top bar, scaffold refresh indicator, empty content area)
- com/vayunmathur/backup/ui/OnboardingScreen.kt
- com/vayunmathur/backup/ui/DashboardScreen.kt
- com/vayunmathur/backup/ui/components/BackendSection.kt

## Verify (this module only)
```
./gradlew :backup:compileDevKotlin
./gradlew :backup:lint
./gradlew :backup:checkMetadata
```
