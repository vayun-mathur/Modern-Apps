# AGENTS.md — wallet/ (':wallet')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `wallet/` + allowed shared modules. Do not root-scan.

_Install: ./install wallet (dev by default)._
- Gradle: :wallet / dir: wallet/
- Package roots present: ui, data, domain, platform, network, intents, sync
- Entry files: MainActivity.kt (sole launcher; extends `MaFragmentActivity` with `hideOverlayWindows = true` and `hideRecentsScreenshot = true`; routes watches to WearMainActivity), Route.kt, Navigation.kt, ui/WearMainActivity.kt
- Deps: :library:room, :library:network, :library:xr, :library:wearlink, :library:log, DataStore preferences, AndroidX Biometric (`BiometricPrompt`), CameraX (core/camera2/lifecycle/view), Wear Compose (material + foundation), ZXing core (barcode rendering + multi-format decoding)
- Assets: `src/main/assets/airports.tsv`, `airlines.tsv`, `aircraft.tsv` (bundled offline IATA tables)
- Metadata: metadata_data/wallet.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** On-device 3-tab digital wallet (`Passes` · `Cards` · `Identity`) with strictly typed structured inputs for international users: Apple Wallet `.pkpass` files, IATA BCBP airline boarding passes with opt-in live flight status, structured loyalty/gift/membership cards, and biometric-gated private identity documents.
**Network note:** Declares `INTERNET` solely for opt-in, user-triggered live flight status lookups on boarding passes through `network/Networking` (`NetworkClient`, OS-pinned to `TrustTier.FIRST_PARTY`, querying `api.maproj.org/api/travel/flight-status`). Never makes requests at startup; all passes, cards, identity documents, country/currency catalogs, IATA BCBP parsing, and AAMVA PDF417 parsing work 100% offline with cached live flight status persisted in Room.
**Key features:**
- **Tab 1 — `Passes` (`Route.PassList`):** Time-sensitive gate/door passes: `.pkpass` import (ACTION_VIEW / ACTION_SEND / in-app file picker into app-private `files/passes/` with archive, entry-count, decompressed-size, and ZIP-slip guards; manifest-only trust `VerifiedManifest` vs `UnsignedOrInvalid`, never claiming Apple certificate verification), IATA Resolution 792 BCBP M1..M9 boarding pass scanning (`domain/BcbpParser` + bundled offline airport/airline/aircraft TSV assets + opt-in live flight status), event tickets, transit/parking passes, and coupons/vouchers. Pinned-first sorting, countdown pills (`Today`, `Tomorrow`, `In N days`, `Expired`), category filter chips (`All`, `Boarding passes`, `Tickets`, `Transit`, `Coupons`, `Expired`), `Hide expired` toggle, and `ScaffoldSearch`.
- **Tab 2 — `Cards` (`Route.Cards`):** Everyday structured cards (`Loyalty & Rewards`, `Gift Cards`, `Memberships & Clubs`) with filter chips (`All`, `Loyalty`, `Gift cards`, `Memberships`) and `Route.EditLoyaltyCard`: 10 ZXing barcode formats (`QR`, `Aztec`, `PDF417`, `Code 128`, `Code 39`, `EAN-13`, `EAN-8`, `UPC-A`, `Codabar`, `ITF`) with validation and live preview, 10 accent colours, international ISO-4217 currency selector (`domain/IsoCurrencies`, defaulting to user locale) + numeric balance, optional masked Gift Card PIN (hidden by default with Reveal toggle + Copy, never synced to Wear), structured Membership tier dropdown (`Standard`, `Silver`, `Gold`, `Platinum`, `VIP`, `Annual`, `Student`, `Family`, `Custom`), and Material 3 `DatePickerDialog` (`Route.WalletDatePickerDialog`) for Member Since and Expiry dates.
- **Tab 3 — `Identity` (`Route.Identity`):** Biometric / device-credential gate (`IdentityLockGate`, `WalletPrefs.lockIdentityTab`, default `true` when device has biometrics/screen lock enrolled; graceful unlock when no screen lock exists; one-tap `"Lock now"`), filter chips (`All`, `Travel`, `Government`, `Insurance`, `Org`), and 9 strictly typed international `IdentityDocumentType`s (`PASSPORT`, `DRIVERS_LICENSE`, `NATIONAL_ID`, `VISA_RESIDENCE`, `TRUSTED_TRAVELER`, `TAX_SOCIAL_ID`, `HEALTH_INSURANCE`, `VEHICLE_INSURANCE_REG`, `ORG_ID`) stored as sealed `IdentityFields` JSON in Room v3 `IdentityDocument` table (zero arbitrary key/value lists). Includes automatic Passport 6-month travel-validity warning badge, searchable offline ISO-3166 country picker (`Route.CountryPickerDialog`, `domain/IsoCountries`), Material 3 date pickers for all date fields, optional ANSI AAMVA D20 PDF417 driver's license barcode autofill (`domain/AamvaParser`), internationally neutral sensitive-number masking (`••••1234` with Reveal toggle + one-tap Copy), and app-private front/back document photos under `files/identity_photos/<uuid>.jpg` (EXIF-stripped JPEG, never written to MediaStore, auto-deleted with document).
- **Quality of life:** Automatic max screen brightness on barcode detail and zoom (restored on dispose, toggleable via `WalletPrefs`), tap-to-zoom full-screen high-contrast `Route.BarcodeZoom` modal, pin/favourite items to top, one-tap copy, `Route.EditPassNotes` notes editor, pass duplication, and `.pkpass` file or text sharing.
**Architecture / data-flow:** `MainActivity` (`MaFragmentActivity`, `hideOverlayWindows = true`, `hideRecentsScreenshot = true`) starts `WearWalletSync`, validates incoming VIEW/SEND/open-on-phone intents through `intents/LaunchIntentContract`, and hands requests to `platform/WalletViewModel` (which owns `platform/WalletIdentityOps` for Identity CRUD, lock state, and private photos). `data/WalletRepository` owns Room v3 (`WalletDatabase` with `Pass` + `IdentityDocument` tables, `MIGRATION_1_2`, and `MIGRATION_2_3`), `data/WalletPrefs` owns DataStore preferences (`autoMaxBrightness`, `hideExpired`, `lockIdentityTab`), `data/AviationCatalogLoader` loads bundled IATA TSV assets lazily, and `network/Networking` owns all HTTP calls. `Navigation` hosts route-backed `TabbedPagerScaffold` (`Passes`, `Cards`, `Identity`) starting on `Route.Loading` until `WalletViewModel.hasLoaded` flips true on the first Room emission, then resolves to `Route.PassList`.
**Entry points + reading order:** `Route` (`Loading` / `PassList` / `Cards` / `Identity` / `PassDetail` / `DeletePass` / `ScanBarcode` / `EditLoyaltyCard` / `BarcodeZoom` / `EditPassNotes` / `PasteBarcodeDialog` / `IdentityDetail` / `EditIdentityDocument` / `DeleteIdentityDocument` / `ChooseIdentityTypeDialog` / `WalletDatePickerDialog` / `CountryPickerDialog`) → `MainActivity.kt` → `intents/LaunchIntentContract.kt` → `Navigation.kt` → `platform/WalletViewModel.kt` → `domain/{BcbpParser,AamvaParser,IdentityModels,IdentityRules}.kt` → `data/WalletRepository.kt` → `network/Networking.kt`.
**Gotchas:**
- Never claim Apple signature verification: no certificate chain is checked, only manifest SHA-1 hashes plus the presence of a signature file
- The phone UI never mentions the watch companion; wear sync is silent background work
- `IdentityDocument` rows and `Pass.cardPin` values are strictly excluded from `WearWalletSync` and never leave the phone
- Local loyalty/gift/membership cards and scanned BCBP passes have `fileName = ""`: never delete or FileProvider-share when `fileName` is blank

## One APK, two form factors (phone + watch)
This module is the single Wallet APK for phones and watches: same `applicationId = "com.vayunmathur.wallet"` and signing on both, as the WearLink handshake requires. The manifest declares no `android.hardware.type.watch` feature, plus touchscreen not-required, camera not-required, and `com.google.android.wearable.standalone=false`; `platform/FormFactor.kt` reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` forwards watches to `ui/WearMainActivity` before any phone state loads.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.wallet.WalletWearProtocol`; `sync/WalletWearProtocolTest` pins the wire format and `sync/WearWalletSyncExclusionTest` pins strict identity and PIN exclusion.
- Snapshot: conduit data item (`/wallet/passes`, phone -> watch): non-identity passes in phone order (pinned first, upcoming before expired), capped at ≤30 passes and ≤90,000 JSON bytes. `IdentityDocument` records never sync to watches.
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
- com/vayunmathur/wallet/domain/PkPass.kt, PkPassParser.kt
- com/vayunmathur/wallet/domain/BcbpParser.kt, BcbpModels.kt — IATA Resolution 792 BCBP M1..M9 parser + Julian date resolution
- com/vayunmathur/wallet/domain/AamvaParser.kt — ANSI AAMVA D20 PDF417 driver's license barcode parser (optional autofill)
- com/vayunmathur/wallet/domain/IdentityModels.kt, IdentityRules.kt — 9 strictly typed international `IdentityFields` subtypes, JSON codec, masking, passport 6-month travel-validity warning, ISO-3779 VIN / chassis validation
- com/vayunmathur/wallet/domain/IsoCountries.kt — bundled offline ISO-3166-1 alpha-2 country catalog & search
- com/vayunmathur/wallet/domain/IsoCurrencies.kt — international ISO-4217 currency catalog & numeric balance validation
- com/vayunmathur/wallet/domain/CardModels.kt — structured card categories, membership tiers, tab classifier
- com/vayunmathur/wallet/domain/AviationCatalog.kt — offline IATA airport/airline/aircraft TSV parser + haversine distance
- com/vayunmathur/wallet/domain/WalletBarcodeFormat.kt — 10 barcode formats + structural/GTIN validation
- com/vayunmathur/wallet/domain/CardColors.kt — preset loyalty/card accent colour palette
- com/vayunmathur/wallet/domain/FlightStatus.kt — `LiveFlightStatus`, `FlightPhase`, `FlightStatusParser`
- com/vayunmathur/wallet/domain/PassQuery.kt — search/category/hide-expired filtering, pin ordering, countdown badges, text share formatting
### data/ — Room v3 store, prefs, assets & private files
- com/vayunmathur/wallet/data/Pass.kt, IdentityDocument.kt
- com/vayunmathur/wallet/data/PassDatabase.kt — Room v3 (`Pass` + `IdentityDocument`) + `MIGRATION_1_2`, `MIGRATION_2_3`
- com/vayunmathur/wallet/data/WalletRepository.kt
- com/vayunmathur/wallet/data/WalletPrefs.kt — DataStore owner (`autoMaxBrightness`, `hideExpired`, `lockIdentityTab`)
- com/vayunmathur/wallet/data/IdentityPhotoFiles.kt — app-private EXIF-stripped JPEG photo storage (`files/identity_photos/`)
- com/vayunmathur/wallet/data/AviationCatalogLoader.kt — lazy APK asset loader
- com/vayunmathur/wallet/data/PassBuilders.kt — structured card, BCBP, and duplicate `Pass` builders
- com/vayunmathur/wallet/data/PkPassFiles.kt
- com/vayunmathur/wallet/data/WearWalletStore.kt
### network/ — opt-in live flight status
- com/vayunmathur/wallet/network/Networking.kt — sole network entry point (`NetworkClient`, OS-pinned `TrustTier.FIRST_PARTY`)
### platform/ — ViewModel, biometric gate, camera analyzer, brightness & form factor
- com/vayunmathur/wallet/platform/WalletViewModel.kt, WalletPassOps.kt, WalletIdentityOps.kt
- com/vayunmathur/wallet/platform/IdentityBiometricGate.kt — `BiometricPrompt` (`BIOMETRIC_STRONG or DEVICE_CREDENTIAL`) gate
- com/vayunmathur/wallet/platform/WalletUiContract.kt
- com/vayunmathur/wallet/platform/BarcodeAnalyzer.kt — CameraX + ZXing 10-format analyzer
- com/vayunmathur/wallet/platform/ScreenBrightness.kt — window max-brightness boost/restore
- com/vayunmathur/wallet/platform/FormFactor.kt
### sync/ — wear sync (both sides; identity strictly excluded)
- com/vayunmathur/wallet/sync/WearWalletSync.kt
- com/vayunmathur/wallet/sync/WearLinkBridge.kt
- com/vayunmathur/wallet/sync/ConduitSyncTriggerReceiver.kt, OpenOnPhoneReceiver.kt
### ui/ & ui/dialogs/ — phone + watch screens
- com/vayunmathur/wallet/ui/WalletLoadingScreen.kt, WalletTabNavigationEntries.kt, WalletNavigationEntries.kt, WalletIdentityNavigationEntries.kt
- com/vayunmathur/wallet/ui/PassListScreen.kt, PassCard.kt, PassFilterBar.kt, AddPassFabMenu.kt
- com/vayunmathur/wallet/ui/CardsListScreen.kt, CardFilterBar.kt, AddCardFabMenu.kt, LoyaltyCardEditorScreen.kt, CardEditorCategoryFields.kt
- com/vayunmathur/wallet/ui/IdentityListScreen.kt, IdentityLockGate.kt, IdentityCard.kt, IdentityDetailScreen.kt, IdentityDetailFields.kt, IdentityPhotoSection.kt, IdentityEditorScreen.kt, IdentityEditorTypeFieldsA.kt, IdentityEditorTypeFieldsB.kt, IdentityEditorTypeFieldsC.kt, IdentityTypeLabels.kt
- com/vayunmathur/wallet/ui/StructuredDateField.kt, StructuredCountryField.kt, StructuredDropdownField.kt, MaskedFieldRow.kt
- com/vayunmathur/wallet/ui/PassDetailPlaceholder.kt, PassDetailScreen.kt, PassSummaryCard.kt, BoardingPassHero.kt, LiveFlightStatusCard.kt, PassBarcode.kt
- com/vayunmathur/wallet/ui/BarcodeScannerScreen.kt, CameraBarcodePreview.kt, DeletePassDialog.kt
- com/vayunmathur/wallet/ui/dialogs/BarcodeZoomDialog.kt, EditPassNotesDialog.kt, PasteBarcodeDialog.kt, WalletDatePickerDialog.kt, CountryPickerDialog.kt, ChooseIdentityTypeDialog.kt, DeleteIdentityDialog.kt
- com/vayunmathur/wallet/ui/WearMainActivity.kt, WearRoute.kt, WearPassListScreen.kt, WearPassDetailScreen.kt

## Verify (this module only)
```
./gradlew :wallet:compileDevKotlin :wallet:testDevUnitTest :wallet:compileDevAndroidTestKotlin :wallet:lint :wallet:lintVitalRelease :wallet:detekt :wallet:ktlintCheck :wallet:metadata :checkMetadata -PformFactor=phone
```
