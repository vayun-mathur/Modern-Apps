# AGENTS.md — securemail/ (':securemail')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `securemail/` + allowed shared modules. Do not root-scan.

_Install: ./install securemail (dev by default)._
- Gradle: :securemail / dir: securemail/
- Package roots present: ui, data, domain, platform, network, intents, service, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity before the key gate), Route.kt, Navigation.kt, ui/WearMainActivity.kt
- Deps: :library:network, :library:biometric, :library:work, :library:room, :library:e2ee-openpgp, :library:wearlink, :library:log, :library:xr, Wear Compose (material + foundation)
- Metadata: metadata_data/securemail.md (present)
- Rust: no (native PGP via :library:e2ee-openpgp) / screenshotTest: yes

## Overview
**Purpose:** End-to-end-encrypted mail over the `mail.maemail.org` relay — OpenPGP identity per user, aliases, live WebSocket inbox with a periodic poll backstop. Requires internet.
**Key features:**
- PGP key generation/encrypt/decrypt/sign via the native Rust core (`Pgp` in `:library:e2ee-openpgp`, rPGP in `libe2ee_pgp.so`) — no BouncyCastle
- Biometric-gated unlock: the Keystore-wrapped private key is unwrapped before any mail composes
- Aliases, drafts, outbox retry, and WKD/VKS key lookup for external recipients
**Architecture / data-flow:** `ui/` Compose screens → `platform/MailViewModel` (+ `AliasController`, `DraftsController`) → `data/` Room stores (`MailRepository`, `MailStore`, `InboundStore`) fed by `service/MailSocketService` over `network/MailSocket` (WebSocket) and `platform/MailSyncWorker`; crypto in `domain/pgp/PgpCrypto` + `platform/crypto/KeyManager`. Unlike `email/`, there is no raw IMAP/SMTP and no `network.Networking` object — `network/MailSocket` is the sole network entry point.
**Entry points + reading order:** `Route` (`Loading` / `Onboarding` / `Lock` / `Inbox(folder)` / `Composer` / `Reader(messageId)` / `Out` / `Settings` / `DeleteForeverDialog(messageIds, emptyTrash)` / `MessageDetailsDialog(messageId)`) → `MainActivity.kt` (incoming `SEND`/`SENDTO`/watch open-on-phone intents validated through `intents/SecureMailIntentContract`) → `Navigation.kt` (`rememberLoadingNavBackStack` with `LoadingPage()` rendering `ui/SecureMailLoadingScreen.kt` inside the Inbox bottom bar until `MailViewModel.hasLoaded` emits; `Inbox` and `Out` pair with `Reader` in two-pane mode via `ListPage(detailPlaceholder = { MailDetailPlaceholder() })` + `ListDetailPage()` and `pushOrReplace`) → `platform/MailViewModel.kt` → `data/MailRepository.kt` → `network/MailSocket.kt`.
**Gotchas:**
- `networkSecurity` allows only first-party `mail.maemail.org` pinned to `TrustTier.FIRST_PARTY`; external recipient WKD/VKS lookups run over `wss://mail.maemail.org/mail/ws` (`wkd` / `wkd_result`).
- `MainActivity` is a `MaFragmentActivity` with `autoSetContent = false`: composition is deferred until `unlockIfReady` (which checks Keystore identity off the main thread) succeeds — don't set content before the key gate.
- `android:allowBackup="false"` and deny-all `res/xml/data_extraction_rules.xml` keep vault DB, Keystore-wrapped keys, and config off cloud backup and device transfer.
- `:library:e2ee-openpgp` provides the PGP surface and securemail is its only consumer, so non-mail apps don't link rPGP — keep the PGP surface here, not in shared code.
- `data/MailConfig` is the prefs owner (address token + onboarded flag, non-secret fields only, one process-wide DataStore with `ReplaceFileCorruptionHandler` + `IOException` fallback to defaults); secrets live only in `platform/crypto/KeyManager`'s Keystore-wrapped prefs — never add secrets to `MailConfig`.
- `MailSocketService` owns the live socket lifetime; `MailSyncWorker` is only a backstop poll — don't move delivery onto the worker.

## Key files
### Root — entry + navigation
- com/vayunmathur/securemail/MainActivity.kt
- com/vayunmathur/securemail/Navigation.kt
- com/vayunmathur/securemail/Route.kt
### data/ — Room stores + config
- com/vayunmathur/securemail/data/MailDatabase.kt
- com/vayunmathur/securemail/data/MailRepository.kt
- com/vayunmathur/securemail/data/MailStore.kt
- com/vayunmathur/securemail/data/InboundStore.kt
- com/vayunmathur/securemail/data/Identities.kt
- com/vayunmathur/securemail/data/SenderKeys.kt
- com/vayunmathur/securemail/data/MailConfig.kt — sole prefs owner (non-secret)
### domain/ — pure mail + PGP policy
- com/vayunmathur/securemail/domain/mail/MailPolicy.kt
- com/vayunmathur/securemail/domain/mail/AliasGenerator.kt
- com/vayunmathur/securemail/domain/mail/KeyLookupPolicy.kt
- com/vayunmathur/securemail/domain/mail/MimeCodec.kt
- com/vayunmathur/securemail/domain/pgp/PgpCrypto.kt — `Pgp` (rPGP) wrapper surface
### intents/ — validated exported IPC contracts
- com/vayunmathur/securemail/intents/SecureMailIntentContract.kt — sanitizes `MainActivity` `SEND`/`SENDTO`/`mailto:`/watch intents, validates `BootReceiver` actions, rejects app-private `file://` URIs
### network/ — relay WebSocket (sole network entry)
- com/vayunmathur/securemail/network/MailSocket.kt
- com/vayunmathur/securemail/network/MailSocketWkd.kt — internal `wkd` / `wkd_result` JSON WS codec & lookup helper
### platform/ — ViewModel, controllers, key gate, sync
- com/vayunmathur/securemail/platform/MailViewModel.kt
- com/vayunmathur/securemail/platform/MailViewModelActions.kt — folder/read/envelope extensions on `MailViewModel`
- com/vayunmathur/securemail/platform/AliasController.kt
- com/vayunmathur/securemail/platform/DraftsController.kt
- com/vayunmathur/securemail/platform/OutboxRetry.kt
- com/vayunmathur/securemail/platform/MailSyncWorker.kt
- com/vayunmathur/securemail/platform/BootReceiver.kt
- com/vayunmathur/securemail/platform/IntentState.kt
- com/vayunmathur/securemail/platform/crypto/KeyManager.kt — Keystore-wrapped PGP private key
### Watch experience (ui/ + data/ + sync/ + platform/)
- com/vayunmathur/securemail/ui/WearMainActivity.kt — watch entry (WearShellActivity, exported=false)
- com/vayunmathur/securemail/ui/WearRoute.kt, WearInboxListScreen.kt, WearMessageScreen.kt
- com/vayunmathur/securemail/data/WearSecureMailStore.kt — watch metadata snapshot + pending ops
- com/vayunmathur/securemail/sync/WearSecureMailSync.kt — phone metadata publish + op apply
- com/vayunmathur/securemail/sync/WearLinkBridge.kt, WearWatchStatePublisher.kt, ConduitSyncTriggerReceiver.kt, OpenOnPhoneReceiver.kt
- com/vayunmathur/securemail/platform/FormFactor.kt — watch detection (FEATURE_WATCH)
### service/ — live socket lifetime
- com/vayunmathur/securemail/service/MailSocketService.kt
### ui/ — inbox, reader, composer, onboarding
- com/vayunmathur/securemail/ui/SecureMailLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (Inbox chrome with compose FAB, scaffold refresh indicator, clean empty body; hosted inside `MailBottomBar` with Inbox selected)
- com/vayunmathur/securemail/ui/MailDetailPlaceholder.kt — two-pane detail placeholder on medium/expanded windows before a message is selected
- com/vayunmathur/securemail/ui/InboxScreen.kt
- com/vayunmathur/securemail/ui/ReaderScreen.kt
- com/vayunmathur/securemail/ui/ComposeScreen.kt
- com/vayunmathur/securemail/ui/OnboardingScreen.kt
- com/vayunmathur/securemail/ui/LockScreen.kt
- com/vayunmathur/securemail/ui/OutScreen.kt
- com/vayunmathur/securemail/ui/SettingsScreen.kt
- com/vayunmathur/securemail/ui/NavigationEntries.kt
- com/vayunmathur/securemail/ui/dialogs/DeleteForeverDialog.kt
- com/vayunmathur/securemail/ui/dialogs/MessageDetailsDialog.kt

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the securemail UI renders in a spatial panel; everywhere else it renders directly, unchanged. The watch routing in `MainActivity.onCreate` runs before any of this and composition stays deferred until the key gate, so the watch experience is untouched.

## One APK, two form factors (phone + watch)
Single merged APK (same applicationId/signing; no watch uses-feature, touchscreen not-required, standalone=false; `nativeAbis { armv7 = true }` for the PGP native lib on 32-bit watches). `platform/FormFactor` reads `PackageManager.FEATURE_WATCH`: `MainActivity` forwards watches to `ui/WearMainActivity` before any biometric/PGP unlock; the watch never unwraps a key.

## Wear sync + security call (Watch conduit client)
Protocol in `:library:wearlink` at `com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol`. **Decrypted content never leaves the phone**: PGP keys/passphrase stay phone-side, so the snapshot (`/securemail/snapshot`, 30 messages, ≤90,000 bytes) carries envelope metadata only (date, read state, folder, hasDecryptedBody/unencrypted flags, and sender ONLY when `unencrypted = true` — PGP-encrypted sender addresses are sent as `""` and rendered as `(encrypted sender)` on the watch) — no decrypted subject, body, preview, or encrypted sender exists on the wire. Phone publish via `sync/WearSecureMailSync` (INBOX previews, no decryption performed); watch persists metadata atomically in `data/WearSecureMailStore` (rejecting older `generatedAtMillis`). The only watch op is mark read/unread (`/securemail/op`, serialized DAO `setRead`, no decryption needed), pruned once reflected, absent from a newer snapshot, or expired. Triggers: conduit Connected, debounced Room inbox changes while Connected, watch request (`/securemail/request-sync`), `sync/ConduitSyncTriggerReceiver` (CONDUIT signature permission, phone-only). Open-on-phone launches `MainActivity` via `OpenOnPhoneLauncher` with `wear_open_id` queued for `Route.Reader` only after `!state.locked` so `Route.Lock` is never bypassed. Transport is `WearLinkClientNode` (appId `securemail`); only the Watch conduit app holds Bluetooth permission.

## Watch experience
`ui/WearMainActivity` (WearShellActivity) routes `ui/WearRoute` (Inbox / Message(id)): metadata inbox (sender/time, unread bold) and metadata detail (sender/date/folder, decrypted-on-phone note, Mark read/unread, Open on phone last via `/securemail/open-on-phone` — the phone is the only read/decrypt path). Watch screenshots are `group="wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt` via `:securemail:metadata`.

## Verify (this module only)
```
./gradlew :securemail:compileDevKotlin
./gradlew :securemail:lint :securemail:lintVitalRelease :securemail:testDevUnitTest
./gradlew :securemail:checkMetadata
./gradlew :securemail:metadata
```
