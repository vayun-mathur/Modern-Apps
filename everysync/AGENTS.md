# AGENTS.md — everysync/ (':everysync')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `everysync/` + allowed shared modules. Do not root-scan.

_Install: ./install everysync (dev by default)._
- Gradle: :everysync / dir: everysync/
- Package roots present: ui, data, domain, intents, platform, network, provider, sync
- Entry files: MainActivity.kt, Route.kt, Navigation.kt, EverySyncApplication.kt
- Deps: :library:network, :library:e2ee-p2p, :library:xr (verified in build.gradle.kts)
- Metadata: metadata_data/everysync.md (present; describes accounts/sync)
- Rust: no / screenshotTest: yes

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost` inside `OfflineAware`: on headsets with spatial UI the EverySync UI renders in a spatial panel; everywhere else it renders directly, unchanged.

### Relay server (backend, outside this repo)
Host: `api.maproj.org` (Cloudflare FIRST_PARTY pins). Server checkout: `../location_share_server` (sibling of this repo root, `C:\Users\Vayun\Documents\code\location_share_server`). Live SSH: `ssh root@87.86.80.39`. Env template: `../location_share_server/.env.example` (copy to `.env`, never commit secrets). Full details: root `AGENTS.md` → "Backend server (outside this repo)".

## Overview
**Purpose:** Universal sync hub — personal E2EE vault relay syncing contacts, calendars, passwords, notes, and todos between a user's own devices and shared vaults.
**Key features:**
- E2EE vaults + `everysync://join/<vaultId>?owner=&type=` sharing links (sealed join requests, public ids only, validated via `intents/EverySyncEntryIntents.kt`)
- Five sink types: Calendar / Contacts / Note / Password / Todo (incl. IPC sinks into sibling apps and todo lists)
- WorkManager periodic sync + daily Keystore-encrypted recovery snapshots, rescheduled on boot/update via `BootReceiver`
- Adaptive wide-screen layouts: two-pane accounts list + `AccountDetailPlaceholder` / `AccountDetailScreen` on medium/expanded windows (`ListPage(detailPlaceholder)` + `ListDetailPage`), two-column expanded `AccountDetailScreen` when standalone width >= 840dp, and `DesktopMaxWidthContainer` on list/chooser/settings screens
**Architecture / data-flow:** `intents/EverySyncEntryIntents.kt` (validated entry contracts) + `data/` (accounts, `EverysyncPrefs`, encrypted `TokenStore`/`VaultStore`) + `platform/` (account authenticator, `BootReceiver`, ViewModel) → `provider/` registry + `E2eeProvider` → `sync/` engine/scheduler/worker + relay blob store/merge + vault keys/roster/owner-transfer + `SnapshotStore` → `data/sink/` writers + `domain/format/` iCal/VCard. `EverySyncApplication.onCreate`: `NetworkClient.init(FIRST_PARTY)` → schedule daily snapshot → IO coroutine awaiting hydrated prefs for `SyncScheduler.schedulePeriodicAwait` and running Keystore key migration. `MainActivity`: validates join link via `EverySyncEntryIntents.parseJoinLinkIntent` → `requestToJoin` + snackbar confirm.
**Entry points + reading order:** `EverySyncApplication.kt` → `MainActivity.kt` → `intents/EverySyncEntryIntents.kt` → `Route` (`Loading` / `Accounts` / `AddAccount` / `AccountDetail` / `Settings` / `RestoreSnapshotDialog`) → `Navigation.kt` (starts at `Route.Loading` via `rememberLoadingNavBackStack` until `EverySyncViewModel.hasLoaded` flips true after the initial accounts snapshot loads, then resolves in place to `Route.Accounts`) → `sync/SyncEngine.kt` → `provider/ProviderRegistry.kt`.
**Gotchas:**
- KEEP `EverySyncApplication` — it does real work (network init, hydrated periodic sync scheduling, daily snapshot scheduling, key migration), not boilerplate; manifest `android:name` must stay.
- `singleTop` warm-start join links arrive via `onNewIntent`, not a fresh `onCreate`.
- `android:allowBackup="false"` and `res/xml/data_extraction_rules.xml` exclude all domains from both cloud backup and device-to-device transfer so PQC identity private keys (`personalKemPriv`/`personalDsaPriv`), Keystore-sealed vault keys, encrypted snapshots, and local note blob caches never leave the device through OS backup channels.
- `EverysyncPrefs` (fronted by `Settings`) is the preferences owner and recovers corrupt/out-of-range interval and conflict-policy values to documented defaults; `Log.init` comes from the shared `MaInitProvider`, don't re-add it here.

## Key files
### Root — app init, entry, navigation
- com/vayunmathur/everysync/EverySyncApplication.kt — KEEP: sync scheduling + network init + key migration
- com/vayunmathur/everysync/MainActivity.kt — join-link entry
- com/vayunmathur/everysync/Navigation.kt
- com/vayunmathur/everysync/Route.kt
### intents/ — validated exported entry contracts
- com/vayunmathur/everysync/intents/EverySyncEntryIntents.kt — join-link URI/id/type validation + `BootReceiver` broadcast validation + safe vault/device id checks
### data/ — accounts, preferences, encrypted secret storage
- com/vayunmathur/everysync/data/AccountConfig.kt
- com/vayunmathur/everysync/data/AccountStore.kt
- com/vayunmathur/everysync/data/EverysyncPrefs.kt — preferences owner with corruption recovery + Flows/await readers
- com/vayunmathur/everysync/data/Settings.kt — facade delegating to `EverysyncPrefs`
- com/vayunmathur/everysync/data/TokenStore.kt — Keystore-encrypted sync keys
- com/vayunmathur/everysync/data/VaultStore.kt — Keystore-encrypted vault keys + migration
- com/vayunmathur/everysync/data/RemoteModels.kt
### provider/ — sync-provider registry + impls
- com/vayunmathur/everysync/provider/ProviderRegistry.kt
- com/vayunmathur/everysync/provider/SyncProvider.kt
- com/vayunmathur/everysync/provider/SyncState.kt
- com/vayunmathur/everysync/provider/DataType.kt
- com/vayunmathur/everysync/provider/E2eeProvider.kt
### sync/ — engine, scheduling, relay merge, vault crypto, snapshots
- com/vayunmathur/everysync/sync/SyncEngine.kt
- com/vayunmathur/everysync/sync/SyncScheduler.kt
- com/vayunmathur/everysync/sync/SyncWorker.kt
- com/vayunmathur/everysync/sync/SyncStatus.kt
- com/vayunmathur/everysync/sync/SyncStamps.kt
- com/vayunmathur/everysync/sync/SnapshotStore.kt
- com/vayunmathur/everysync/sync/SnapshotWorker.kt
- com/vayunmathur/everysync/sync/RelayBlobStore.kt
- com/vayunmathur/everysync/sync/RelayMerge.kt
- com/vayunmathur/everysync/sync/VaultBaseline.kt
- com/vayunmathur/everysync/sync/VaultKeys.kt
- com/vayunmathur/everysync/sync/VaultRelayStores.kt
- com/vayunmathur/everysync/sync/VaultRoster.kt
- com/vayunmathur/everysync/sync/OwnerTransfer.kt
- com/vayunmathur/everysync/sync/adapters/CalendarKind.kt
- com/vayunmathur/everysync/sync/adapters/ContactKind.kt
- com/vayunmathur/everysync/sync/adapters/NoteKind.kt
- com/vayunmathur/everysync/sync/adapters/PasswordKind.kt
- com/vayunmathur/everysync/sync/adapters/TodoKind.kt
- com/vayunmathur/everysync/sync/adapters/TodoListKind.kt
### data/sink/ + domain/format/ — sinks and iCal/VCard formats
- com/vayunmathur/everysync/data/sink/CalendarSink.kt
- com/vayunmathur/everysync/data/sink/ContactsSink.kt
- com/vayunmathur/everysync/data/sink/NoteSink.kt
- com/vayunmathur/everysync/data/sink/PasswordSink.kt
- com/vayunmathur/everysync/data/sink/TodoSink.kt
- com/vayunmathur/everysync/data/sink/TodoIpcSink.kt
- com/vayunmathur/everysync/data/sink/TodoListIpcSink.kt
- com/vayunmathur/everysync/domain/format/ICalendar.kt
- com/vayunmathur/everysync/domain/format/VCard.kt
### network/ + platform/ + ui/ — relay transport, ViewModel, screens
- com/vayunmathur/everysync/network/remote/RelaySync.kt
- com/vayunmathur/everysync/network/remote/RelayCursorStore.kt
- com/vayunmathur/everysync/platform/BootReceiver.kt — reschedule on boot/update via `goAsync` + hydrated prefs
- com/vayunmathur/everysync/platform/Authenticator.kt — account authenticator + service
- com/vayunmathur/everysync/platform/EverySyncViewModel.kt
- com/vayunmathur/everysync/platform/EverySyncVaults.kt
- com/vayunmathur/everysync/platform/EverySyncUiContract.kt
- com/vayunmathur/everysync/ui/EverysyncLoadingScreen.kt — stateless startup loading screen for `Route.Loading`
- com/vayunmathur/everysync/ui/AccountsScreen.kt — accounts list with multi-pane selection state and `DesktopMaxWidthContainer`
- com/vayunmathur/everysync/ui/AccountDetailPlaceholder.kt — empty detail pane for medium/expanded two-pane navigation
- com/vayunmathur/everysync/ui/AddAccountScreen.kt
- com/vayunmathur/everysync/ui/AccountDetailScreen.kt — single-column or expanded two-column detail screen
- com/vayunmathur/everysync/ui/SettingsScreen.kt
- com/vayunmathur/everysync/ui/SyncHealthSection.kt — polite live-region sync error banner
- com/vayunmathur/everysync/ui/VaultSharingSection.kt
- com/vayunmathur/everysync/ui/SnapshotSection.kt — snapshot rows; Restore pushes `Route.RestoreSnapshotDialog`
- com/vayunmathur/everysync/ui/dialogs/RestoreSnapshotDialog.kt — stateless restore confirmation rendered by the dialog route entry in `Navigation.kt`

## Verify (this module only)
```
./gradlew :everysync:compileDevKotlin
./gradlew :everysync:lint
./gradlew :everysync:lintVitalRelease
./gradlew :everysync:detekt
./gradlew :everysync:testDevUnitTest
```
