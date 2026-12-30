# AGENTS.md — wallet/ (':wallet')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `wallet/` + allowed shared modules. Do not root-scan.

_Install: ./install wallet (dev by default)._
- Gradle: :wallet / dir: wallet/
- Package roots present: ui, data, domain, platform, network, intents, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt, Navigation.kt, ui/WearMainActivity.kt
- Deps: :library:room, :library:network, :library:xr, :library:wearlink, :library:log, DataStore preferences, CameraX (core/camera2/lifecycle/view), Wear Compose (material + foundation), ZXing core (barcode rendering + multi-format decoding)
- Assets: `src/main/assets/airports.tsv`, `airlines.tsv`, `aircraft.tsv` (bundled offline IATA tables)
- Metadata: metadata_data/wallet.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** On-device wallet for Apple Wallet `.pkpass` files, offline loyalty/membership/gift cards, and scanned IATA Resolution 792 BCBP airline boarding passes with opt-in live flight status.
**Network note:** Declares `INTERNET` solely for opt-in, user-triggered live flight status lookups on boarding passes through `network/Networking` (`NetworkClient` + `TrustBundle.FIRST_PARTY`, querying `api.maproj.org/api/travel/flight-status`). Never makes requests at startup; all passes, loyalty cards, IATA BCBP parsing, and airport/airline resolution work 100% offline with cached live flight status persisted in Room.
**Key features:**
- **`.pkpass` import:** ACTION_VIEW / ACTION_SEND (`application/vnd.apple.pkpass` + `octet-stream`) validated through `intents/LaunchIntentContract` and via the in-app file picker; bundles copy atomically into `files/passes/<prefix>_<sha256>.pkpass` with strict archive, entry-count, decompressed-size, and ZIP-slip guards. Trust is manifest-only (`VerifiedManifest` when `signature` exists and every `manifest.json` SHA-1 matches, otherwise `UnsignedOrInvalid`; Apple certificate chains are never verified).
- **Loyalty, membership & gift cards (offline):** Create or edit via `Route.EditLoyaltyCard` (or pre-filled from the camera scanner) with store name, card/member number, 10 ZXing barcode formats (`QR`, `Aztec`, `PDF417`, `Code 128`, `Code 39`, `EAN-13`, `EAN-8`, `UPC-A`, `Codabar`, `ITF`) with format validation and live preview, 10 accent colours, category choice, optional balance/points, optional expiry date, and notes.
- **IATA BCBP M1 boarding-pass scanner + live flight status:** CameraX + ZXing `BarcodeAnalyzer` (with portrait 90-degree rotation fallback, flashlight toggle, and `Route.PasteBarcodeDialog` manual fallback) auto-detects IATA Resolution 792 `M1..M9` strings via pure `domain/BcbpParser` (passenger name, PNR, origin/destination IATA, operating carrier + flight number, year-boundary-safe Julian flight date, cabin class, seat, sequence, conditional e-ticket/frequent-flyer/baggage/fast-track, multi-leg support), resolves airports/cities/UTC offsets/great-circle distance and airlines from bundled TSV assets, preserves the exact raw barcode byte-for-byte, and supports opt-in pull-to-refresh / button live flight status via `network/Networking` cached in `Pass.flightStatusJson`.
- **Quality of life:** Automatic max screen brightness on barcode detail and zoom (restored on dispose, toggleable via `WalletPrefs`), tap-to-zoom full-screen high-contrast `Route.BarcodeZoom` modal, pin/favourite passes to top (`Pinned` section), `ScaffoldSearch` top-bar search + category filter chips (`All`, `Boarding passes`, `Tickets`, `Loyalty`, `Coupons`, `Expired`) + `Hide expired` toggle, countdown/expiry pills (`Today`, `Tomorrow`, `In N days`, `Expired`), one-tap copy for PNR/codes/fields, `Route.EditPassNotes` notes editor, pass duplication, and `.pkpass` file or text sharing.
**Architecture / data-flow:** `MainActivity` initializes `Networking.init(applicationContext)` and `WearWalletSync`, validates incoming VIEW/SEND/open-on-phone intents through `intents/LaunchIntentContract`, and hands requests to `platform/WalletViewModel`. `data/WalletRepository` owns Room v2 (`PassDatabase` with `MIGRATION_1_2`), `data/WalletPrefs` owns DataStore preferences (`autoMaxBrightness`, `hideExpired`), `data/AviationCatalogLoader` loads bundled IATA TSV assets lazily, and `network/Networking` owns all HTTP calls. `Navigation` starts on `Route.Loading` until `WalletViewModel.hasLoaded` flips true on the first Room emission, then resolves to `Route.PassList`.
**Entry points + reading order:** `Route` (`Loading` / `PassList` / `PassDetail` / `DeletePass` / `ScanBarcode` / `EditLoyaltyCard` / `BarcodeZoom` / `EditPassNotes` / `PasteBarcodeDialog`) → `MainActivity.kt` → `intents/LaunchIntentContract.kt` → `Navigation.kt` → `platform/WalletViewModel.kt` → `domain/BcbpParser.kt` → `data/WalletRepository.kt` → `network/Networking.kt`.
**Gotchas:**
- Never claim Apple signature verification: no certificate chain is checked, only manifest SHA-1 hashes plus the presence of a signature file
- The phone UI never mentions the watch companion; wear sync is silent background work
- Local loyalty cards and scanned BCBP passes have `fileName = ""`: never delete or FileProvider-share when `fileName` is blank

## One APK, two form factors (phone + watch)
This module is the single Wallet APK for phones and watches: same `applicationId = "com.vayunmathur.wallet"` and signing on both, as the WearLink handshake requires. The manifest declares no `android.hardware.type.watch` feature, plus touchscreen not-required, camera not-required, and `com.google.android.wearable.standalone=false`; `platform/FormFactor.kt` reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` forwards watches to `ui/WearMainActivity` before any phone state loads.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.wallet.WalletWearProtocol`; `sync/WalletWearProtocolTest` pins the wire format.
- Snapshot: conduit data item (`/wallet/passes`, phone -> watch): passes in phone order (pinned first, upcoming before expired), capped at ≤30 passes and ≤90,000 JSON bytes.
- Watch -> phone: sync request (`/wallet/request-sync`) and open-on-phone (`/wallet/open-on-phone`).
- **Transport:** `sync/WearWalletSync.kt` and `sync/WearLinkBridge.kt` use `WearLinkClientNode` (appId `wallet`); no Bluetooth permission. Watch state persists in `data/WearWalletStore` and renders offline.

## Watch experience (in this module)
- `ui/WearMainActivity` routes `ui/WearRoute` over `WearPassListScreen` -> `WearPassDetailScreen` with fields and `PassBarcode` (all 10 formats). Read-only on watch with standard open-on-phone conduit action last.
- Watch listing screenshots live in `src/screenshotTest/.../ui/WearMetadataPreviews.kt` (`group = "wear"`).

## Android XR (same APK on headsets)
The build-logic app convention injects spatial XR manifest features (`required="false"`). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`.

## Key files
### Root — entry + navigation
- com/vayunmathur/wallet/MainActivity.kt
- com/vayunmathur/wallet/Navigation.kt
- com/vayunmathur/wallet/Route.kt
### intents/ — validated launch & deep-link IPC contract
- com/vayunmathur/wallet/intents/LaunchIntentContract.kt
### domain/ — pure models, parsers & query rules (no Android)
- com/vayunmathur/wallet/domain/PkPass.kt
- com/vayunmathur/wallet/domain/PkPassParser.kt
- com/vayunmathur/wallet/domain/BcbpParser.kt, BcbpModels.kt — IATA Resolution 792 BCBP M1..M9 parser + Julian date resolution
- com/vayunmathur/wallet/domain/AviationCatalog.kt — offline IATA airport/airline/aircraft TSV parser + haversine distance
- com/vayunmathur/wallet/domain/WalletBarcodeFormat.kt — 10 barcode formats + structural/GTIN validation
- com/vayunmathur/wallet/domain/CardColors.kt — preset loyalty/card accent colour palette
- com/vayunmathur/wallet/domain/FlightStatus.kt — `LiveFlightStatus`, `FlightPhase`, `FlightStatusParser`
- com/vayunmathur/wallet/domain/PassQuery.kt — search/category/hide-expired filtering, pin ordering, countdown badges, text share formatting
### data/ — Room v2 store, prefs, assets & bundle files
- com/vayunmathur/wallet/data/Pass.kt
- com/vayunmathur/wallet/data/PassDatabase.kt — Room v2 + `MIGRATION_1_2`
- com/vayunmathur/wallet/data/WalletRepository.kt
- com/vayunmathur/wallet/data/WalletPrefs.kt — DataStore owner (`autoMaxBrightness`, `hideExpired`)
- com/vayunmathur/wallet/data/AviationCatalogLoader.kt — lazy APK asset loader
- com/vayunmathur/wallet/data/PassBuilders.kt — loyalty, BCBP, and duplicate `Pass` builders
- com/vayunmathur/wallet/data/PkPassFiles.kt
- com/vayunmathur/wallet/data/WearWalletStore.kt
### network/ — opt-in live flight status
- com/vayunmathur/wallet/network/Networking.kt — sole network entry point (`NetworkClient` + `TrustBundle.FIRST_PARTY`)
### platform/ — ViewModel, camera analyzer, brightness & form factor
- com/vayunmathur/wallet/platform/WalletViewModel.kt, WalletPassOps.kt
- com/vayunmathur/wallet/platform/WalletUiContract.kt
- com/vayunmathur/wallet/platform/BarcodeAnalyzer.kt — CameraX + ZXing 10-format analyzer
- com/vayunmathur/wallet/platform/ScreenBrightness.kt — window max-brightness boost/restore
- com/vayunmathur/wallet/platform/FormFactor.kt
### sync/ — wear sync (both sides)
- com/vayunmathur/wallet/sync/WearWalletSync.kt
- com/vayunmathur/wallet/sync/WearLinkBridge.kt
- com/vayunmathur/wallet/sync/ConduitSyncTriggerReceiver.kt, OpenOnPhoneReceiver.kt
### ui/ & ui/dialogs/ — phone + watch screens
- com/vayunmathur/wallet/ui/WalletLoadingScreen.kt, WalletNavigationEntries.kt
- com/vayunmathur/wallet/ui/PassListScreen.kt, PassCard.kt, PassFilterBar.kt, AddPassFabMenu.kt
- com/vayunmathur/wallet/ui/PassDetailPlaceholder.kt
- com/vayunmathur/wallet/ui/PassDetailScreen.kt, PassSummaryCard.kt, BoardingPassHero.kt, LiveFlightStatusCard.kt
- com/vayunmathur/wallet/ui/PassBarcode.kt
- com/vayunmathur/wallet/ui/LoyaltyCardEditorScreen.kt
- com/vayunmathur/wallet/ui/BarcodeScannerScreen.kt, CameraBarcodePreview.kt
- com/vayunmathur/wallet/ui/DeletePassDialog.kt
- com/vayunmathur/wallet/ui/dialogs/BarcodeZoomDialog.kt, EditPassNotesDialog.kt, PasteBarcodeDialog.kt
- com/vayunmathur/wallet/ui/WearMainActivity.kt, WearRoute.kt, WearPassListScreen.kt, WearPassDetailScreen.kt

## Verify (this module only)
```
./gradlew :wallet:compileDevKotlin :wallet:testDevUnitTest :wallet:lint :wallet:lintVitalRelease :wallet:metadata -PformFactor=phone
```
