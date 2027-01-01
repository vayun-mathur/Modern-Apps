# AGENTS.md — passwords/ (':passwords')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `passwords/` + allowed shared modules. Do not root-scan.

_Install: ./install passwords (dev by default)._
- Gradle: :passwords / dir: passwords/
- Package roots present: ui, data, domain, platform, sync
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:biometric, :library:room, :library:network, :library:xr
- Metadata: metadata_data/passwords.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Offline password manager + passkey provider + autofill service + FIDO caBLE security key, with KDBX-file sync. Vault encrypts behind biometric keys.
**Key features:**
- Passwords + TOTP with domain-match fill; imports from Bitwarden/Chrome/Firefox/LastPass/1Password/Dashlane
- Passkeys as an Android credential provider (`PasskeyCredentialService`, `PasskeyEntries`); autofill via `PasswordAutofillService`
- KDBX sync to a user-chosen file (`KdbxSyncEngine` + scheduler/worker over the Rust KDBX core); caBLE v2 tunnel (`cable.brlyjgemzzwqb.org`, domain id `322`, sole allowed host in `networkSecurity`) turns the phone into a desktop security key (only network use)
**Architecture / data-flow:** `ui/` vault + passkey + settings → `platform/PasswordsViewModel` → `data/PasswordRepository` over Room (`Password`/`Passkey`/`SyncSnapshot`) with field-level AES-256-GCM encryption (`data/VaultCrypto`) keyed by the in-memory biometric DEK in `data/VaultSession` (never persisted to disk or mirrored to a non-auth key; non-secret autofill metadata stays readable via `PasswordDao.getAutofillIndex()` while locked); `domain/` holds pure credential logic (CBOR, merge, TOTP, domain-match); composition stays locked (`MaFragmentActivity`, `autoSetContent=false`, `FLAG_SECURE`) until the biometric gate passes, then `Navigation` starts on `Route.Loading` (`PasswordsLoadingScreen`) via `rememberLoadingNavBackStack` until `PasswordsViewModel.hasLoaded` flips true after both passwords and passkeys Room queries emit and resolves to `Route.Menu` (with a two-pane detail placeholder on medium/expanded windows, and `DesktopContentMaxWidth` / two-column expanded layouts in `PasswordScreen`, `PasswordEditScreen`, and `PasskeyScreen`); `MainActivity.onResume` re-prompts biometrics when `VaultSession` expires; everysync relays vault snapshots via `sync/EntryMapper`.
**Entry points + reading order:** `Route` → `MainActivity.kt` (biometric gate first) → `Navigation.kt` → `platform/PasswordsViewModel.kt` → `data/PasswordRepository.kt` → `sync/KdbxSyncEngine.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `OfflineAware { Navigation }` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the passwords UI renders in a spatial panel; everywhere else it renders directly, unchanged. The biometric gate in `MainActivity.onCreateBeforeContent` runs before any of this and composition still waits for it (`autoSetContent=false`), so the unlock flow is untouched.

**Gotchas:**
- Biometric-gated `MaFragmentActivity` pattern (shared with photos): never render vault content before unlock succeeds
- caBLE is a full FIDO stack (`platform/cable/` Noise/P-256/CTAP) — touch it only with the spec beside you
- KDBX crypto runs in Rust (`util/KdbxNative`); Kotlin side is orchestration only

## Key files
### Root — entry + navigation
- com/vayunmathur/passwords/MainActivity.kt — biometric gate before composition
- com/vayunmathur/passwords/Navigation.kt
- com/vayunmathur/passwords/Route.kt
### data/ — biometric-encrypted Room vault
- com/vayunmathur/passwords/data/VaultCrypto.kt — per-column AES-256-GCM encryption (`v1:` strings, `MAV1` private-key blobs) with per-column AAD bindings
- com/vayunmathur/passwords/data/VaultSession.kt — in-memory biometric DEK holder with 5-minute expiration and automatic wipe on lock/expiry
- com/vayunmathur/passwords/data/PasswordDatabase.kt — Room entities, `AutofillIndexEntry` locked-safe projection, DAOs, migrations
- com/vayunmathur/passwords/data/PasswordRepository.kt — RoomRepository encrypting/decrypting secret columns via `VaultCrypto`/`VaultSession` and migrating legacy plaintext rows on unlock
- com/vayunmathur/passwords/data/Password.kt
- com/vayunmathur/passwords/data/Passkey.kt
- com/vayunmathur/passwords/data/PasskeyStore.kt
- com/vayunmathur/passwords/data/Converters.kt
- com/vayunmathur/passwords/data/SyncSnapshot.kt
- com/vayunmathur/passwords/data/SyncSnapshotDao.kt
### domain/ — pure credential logic (no Android)
- com/vayunmathur/passwords/domain/CredentialMerge.kt
- com/vayunmathur/passwords/domain/DomainMatch.kt
- com/vayunmathur/passwords/domain/TOTP.kt
- com/vayunmathur/passwords/domain/Cbor.kt
- com/vayunmathur/passwords/domain/ImportSource.kt
- com/vayunmathur/passwords/domain/PasskeyLink.kt
- com/vayunmathur/passwords/domain/WebsiteInput.kt — pending-website merge/validation for the edit form (the IME Send action and the trailing + icon commit through it; Save does not)
### platform/ — ViewModel, autofill, passkeys, backup
- com/vayunmathur/passwords/platform/PasswordsViewModel.kt
- com/vayunmathur/passwords/platform/PasswordsUiContract.kt
- com/vayunmathur/passwords/platform/PasswordAutofillService.kt — biometric-gated autofill fill/save service using locked-safe index matching and `AutofillAuthActivity`
- com/vayunmathur/passwords/platform/AutofillStructureParser.kt — multi-form HTML/native login field detector supporting multi-step forms, focus disambiguation, and non-credential exclusion
- com/vayunmathur/passwords/platform/AutofillPendingSaveStore.kt — single-use in-memory store keeping pending locked autofill saves out of `Intent` extras
- com/vayunmathur/passwords/platform/PasskeyCredentialService.kt
- com/vayunmathur/passwords/platform/PasskeyEntries.kt
- com/vayunmathur/passwords/platform/PasskeyUtils.kt
- com/vayunmathur/passwords/platform/AppBackupAgent.kt
- com/vayunmathur/passwords/platform/KdbxBackupFormat.kt
### platform/cable/ — FIDO caBLE security-key stack
- com/vayunmathur/passwords/platform/cable/CableActivity.kt
- com/vayunmathur/passwords/platform/cable/CableService.kt
- com/vayunmathur/passwords/platform/cable/CableSession.kt
- com/vayunmathur/passwords/platform/cable/CableTunnel.kt
- com/vayunmathur/passwords/platform/cable/CableAdvertiser.kt
- com/vayunmathur/passwords/platform/cable/CableQr.kt
- com/vayunmathur/passwords/platform/cable/CableEid.kt
- com/vayunmathur/passwords/platform/cable/CableKeys.kt
- com/vayunmathur/passwords/platform/cable/Crypter.kt
- com/vayunmathur/passwords/platform/cable/Noise.kt
- com/vayunmathur/passwords/platform/cable/P256.kt
- com/vayunmathur/passwords/platform/cable/Ctap.kt
- com/vayunmathur/passwords/platform/cable/CtapProcessor.kt
- com/vayunmathur/passwords/platform/cable/CborReader.kt
- com/vayunmathur/passwords/platform/cable/TunnelDomains.kt — CTAP 2.2 caBLE v2 tunnel-domain decoder (`DEFAULT_ID = 322` → `cable.brlyjgemzzwqb.org`)
- com/vayunmathur/passwords/platform/cable/WebAuthnAuthenticator.kt
### sync/ — KDBX file sync + relay mapping
- com/vayunmathur/passwords/sync/KdbxSyncContracts.kt — `KdbxSyncResult`, `KdbxDocument`, `KdbxCodec` contracts
- com/vayunmathur/passwords/sync/KdbxSyncEngine.kt
- com/vayunmathur/passwords/sync/KdbxSyncScheduler.kt
- com/vayunmathur/passwords/sync/KdbxSyncWorker.kt
- com/vayunmathur/passwords/sync/KdbxSyncSettings.kt
- com/vayunmathur/passwords/sync/KdbxPasswordHelper.kt
- com/vayunmathur/passwords/sync/EntryMapper.kt — everysync relay mapping
### util/ — Rust KDBX bridge
- com/vayunmathur/passwords/util/KdbxNative.kt — JNI bridge, orchestration only in Kotlin
### ui/ — vault, passkeys, settings
- com/vayunmathur/passwords/ui/PasswordsLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (home search bar, settings action, add FAB, scaffold refresh indicator, empty content area)
- com/vayunmathur/passwords/ui/VaultDetailPlaceholder.kt — two-pane detail placeholder shown on medium/expanded windows before an entry is selected
- com/vayunmathur/passwords/ui/PasswordScreen.kt
- com/vayunmathur/passwords/ui/PasswordHeaderCard.kt — header card showing entry initial avatar, title, and user subtitle
- com/vayunmathur/passwords/ui/PasswordSecretCard.kt — masked/revealed password card with visibility toggle and copy action
- com/vayunmathur/passwords/ui/PasswordPage.kt
- com/vayunmathur/passwords/ui/PasswordEditScreen.kt
- com/vayunmathur/passwords/ui/PasswordEditPage.kt
- com/vayunmathur/passwords/ui/PasswordScreenSection.kt
- com/vayunmathur/passwords/ui/PasskeyPage.kt
- com/vayunmathur/passwords/ui/PasskeyScreen.kt — stateless passkey detail rendered by `PasskeyPage`
- com/vayunmathur/passwords/ui/PasskeyAuthActivity.kt
- com/vayunmathur/passwords/ui/AutofillAuthActivity.kt — translucent biometric unlock host returning decrypted autofill datasets or committing pending locked saves
- com/vayunmathur/passwords/ui/dialogs/PasskeyLinkDialog.kt
- com/vayunmathur/passwords/ui/dialogs/PasskeyLinkDialogRoute.kt — route host binding `PasskeyLinkDialog` to `PasswordsViewModel`
- com/vayunmathur/passwords/ui/dialogs/VaultPasswordDialog.kt
- com/vayunmathur/passwords/ui/dialogs/VaultPasswordDialogRoute.kt — route host storing the KDBX passphrase on IO before popping
- com/vayunmathur/passwords/ui/dialogs/ResolveQuarantineDialog.kt
- com/vayunmathur/passwords/ui/MenuScreen.kt
- com/vayunmathur/passwords/ui/MenuPage.kt
- com/vayunmathur/passwords/ui/SettingsPage.kt
- com/vayunmathur/passwords/ui/AutofillSettingsActivity.kt

## Verify (this module only)
```
./gradlew :passwords:compileDevKotlin
./gradlew :passwords:lint
./gradlew :passwords:checkMetadata
```
