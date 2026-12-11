# AGENTS.md — wallet/ (':wallet')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `wallet/` + allowed shared modules. Do not root-scan.

_Install: ./install wallet (dev by default)._
- Gradle: :wallet / dir: wallet/
- Package roots present: ui, data, domain, platform, intents, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt, Navigation.kt, ui/WearMainActivity.kt
- Deps: :library:room, :library:xr, :library:wearlink, :library:log, Wear Compose (material + foundation), ZXing core (barcode rendering)
- Metadata: metadata_data/wallet.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Holds Apple Wallet .pkpass files on-device: import, list, show with a large barcode, share back out, delete. 100% offline; no network permission.
**Key features:**
- Import via ACTION_VIEW / ACTION_SEND for .pkpass (application/vnd.apple.pkpass, with an octet-stream fallback) validated through `intents/LaunchIntentContract` and via the in-app file picker; the original bundle is copied atomically into app-private `files/passes/<prefix>_<sha256>.pkpass` with strict archive, entry-count, decompressed-size, and ZIP-slip guards
- Pure domain parser reads pass.json (boardingPass/eventTicket/coupon/generic/storeCard, front and back fields, `barcode` or `barcodes[]`, relevant/expiration dates, colours, organisation, logo text)
- Trust is manifest-only: VerifiedManifest when a signature file is present and every manifest.json SHA-1 matches the file bytes, otherwise UnsignedOrInvalid. The Apple certificate chain is never verified and the UI badge says so
- Room Pass rows (serial + passTypeIdentifier unique), list grouped by kind with upcoming relevant dates first (adaptive multi-column grid on wide single panes and two-pane list + `PassDetailPlaceholder` on medium/expanded windows), detail with large white-quiet-zone ZXing barcode (QR/Aztec/PDF417/Code 128), expired styling, share of the original file via `FileProvider` (`files/passes/` only) + `ExternalIntents`, delete that also removes the stored file
**Architecture / data-flow:** `MainActivity` validates incoming VIEW/SEND/open-on-phone intents through `intents/LaunchIntentContract` and queues validated requests on `platform/WalletViewModel` (`SavedStateHandle`-backed `openPassId`, transient feedback via `AppMessages`); `data/PkPassFiles` reads and unzips bundles with bounded size/path checks, `domain/PkPassParser` parses and verifies purely, and `data/WalletRepository` stores rows over Room. `Navigation` starts on `Route.Loading` (`rememberLoadingNavBackStack` + `LoadingPage()`) until `WalletViewModel.hasLoaded` flips true on the first Room passes emission (even when empty), then resolves to `Route.PassList` (paired with `PassDetailPlaceholder` on two-pane layouts). `ui/` loading/list/placeholder/detail/delete-dialog screens are stateless over the ViewModel flows.
**Entry points + reading order:** `Route` (`Loading` / `PassList` / `PassDetail(id)` / `DeletePass(id)`) → `MainActivity.kt` → `intents/LaunchIntentContract.kt` → `Navigation.kt` → `platform/WalletViewModel.kt` → `data/PkPassFiles.kt` → `domain/PkPassParser.kt`.
**Gotchas:**
- Never claim Apple signature verification: no certificate chain is checked, only manifest SHA-1 hashes plus the presence of a signature file
- The phone UI never mentions the watch companion; wear sync is silent background work

## One APK, two form factors (phone + watch)
This module is the single Wallet APK for phones and watches: same `applicationId = "com.vayunmathur.wallet"` and signing on both, as the WearLink handshake requires. The manifest declares no `android.hardware.type.watch` feature, plus touchscreen not-required and `com.google.android.wearable.standalone=false`; `platform/FormFactor.kt` reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the sole launcher entry) forwards watches to `ui/WearMainActivity` (a `WearShellActivity`, `exported=false`, no launcher filter) before any phone state loads.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.wallet.WalletWearProtocol`; the golden-JSON tests in this module (`sync/WalletWearProtocolTest`) pin the shared code's wire format.
- Snapshot: conduit data item (`/wallet/passes`, phone -> watch): passes in phone order (upcoming first, expired last), each with id, kind, org, description/logoText, primary (≤4) + secondary (≤4) + other (auxiliary+back, ≤8) fields (label ≤60, value ≤200 chars), relevant/expiration dates, colours, barcode format+message (≤1,024 chars). Caps: ≤30 passes, ≤90,000 JSON bytes (`truncated` flags loss), dropping from the end.
- Watch -> phone: sync request message (`/wallet/request-sync`) and open-on-phone (`/wallet/open-on-phone` with the pass id, following the notes `OpenOnPhoneReceiver` pattern).
- **Transport: Watch conduit client only** — phone side `sync/WearWalletSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (appId `wallet`); wallet holds no Bluetooth permission. With the Watch app absent sync idles honestly. Push trigger: `sync/ConduitSyncTriggerReceiver` (CONDUIT signature permission, inert on watches). Watch state persists in `data/WearWalletStore` (persisted snapshot JSON, mutex-serialized atomic writes, corruption recovery) and renders fully offline.

## Watch experience (in this module)
- `ui/WearMainActivity` routes `ui/WearRoute` over the pass list (upcoming first, expired dimmed) -> pass detail with fields and a large barcode/QR rendered on the watch (the phone `PassBarcode`, sized by its watch-width layout with a white quiet-zone container). The watch is read-only: no pass changes originate there, and the detail's only action is the standard open-on-phone conduit action, last.
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:wallet:metadata` into `metadata_data/photos/wallet/wear/`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the wallet UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry + navigation
- com/vayunmathur/wallet/MainActivity.kt
- com/vayunmathur/wallet/Navigation.kt
- com/vayunmathur/wallet/Route.kt
### intents/ — validated launch & deep-link IPC contract
- com/vayunmathur/wallet/intents/LaunchIntentContract.kt
### domain/ — pure pkpass model (no Android)
- com/vayunmathur/wallet/domain/PkPass.kt
- com/vayunmathur/wallet/domain/PkPassParser.kt
### data/ — Room store + bundle files
- com/vayunmathur/wallet/data/Pass.kt
- com/vayunmathur/wallet/data/PassDatabase.kt
- com/vayunmathur/wallet/data/WalletRepository.kt
- com/vayunmathur/wallet/data/PkPassFiles.kt
### platform/ — ViewModel + form factor
- com/vayunmathur/wallet/platform/WalletViewModel.kt
- com/vayunmathur/wallet/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
### sync/ — wear sync (both sides)
- com/vayunmathur/wallet/sync/WearWalletSync.kt — phone conduit client node; snapshot publish, sync-request and open-on-phone handling
- com/vayunmathur/wallet/sync/WearLinkBridge.kt — watch conduit client node; snapshot receive into the store, sync requests
- com/vayunmathur/wallet/sync/ConduitSyncTriggerReceiver.kt, OpenOnPhoneReceiver.kt
### Watch experience (ui/ + data/)
- com/vayunmathur/wallet/ui/WearMainActivity.kt — watch entry (WearShellActivity)
- com/vayunmathur/wallet/ui/WearRoute.kt, WearPassListScreen.kt, WearPassDetailScreen.kt
- com/vayunmathur/wallet/data/WearWalletStore.kt — watch cache (persisted snapshot)
### ui/ — loading, list, placeholder, detail, barcode, delete dialog
- com/vayunmathur/wallet/ui/WalletLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (app bar, import FAB, scaffold refresh indicator, empty body)
- com/vayunmathur/wallet/ui/PassListScreen.kt
- com/vayunmathur/wallet/ui/PassDetailPlaceholder.kt — two-pane detail placeholder shown on medium/expanded screens before a pass is selected
- com/vayunmathur/wallet/ui/PassDetailScreen.kt
- com/vayunmathur/wallet/ui/PassBarcode.kt
- com/vayunmathur/wallet/ui/DeletePassDialog.kt

## Verify (this module only)
```
./gradlew :wallet:compileDevKotlin :wallet:testDevUnitTest :wallet:lint :wallet:lintVitalRelease :wallet:metadata
```
