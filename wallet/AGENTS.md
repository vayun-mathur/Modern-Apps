
# AGENTS.md — wallet/ (':wallet')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `wallet/` + allowed shared modules. Do not root-scan.

_Install: ./install wallet (dev by default)._
- Gradle: :wallet / dir: wallet/
- Package roots present: ui, data, domain, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:xr, ZXing core (barcode rendering, same pattern as :euicc)
- Metadata: metadata_data/wallet.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Holds Apple Wallet .pkpass files on-device: import, list, show with a large barcode, share back out, delete. 100% offline; no network permission.
**Key features:**
- Import via ACTION_VIEW / ACTION_SEND for .pkpass (application/vnd.apple.pkpass, with an octet-stream fallback) and via the in-app file picker; the original bundle is copied into app-private `files/passes/<serial>.pkpass`
- Pure domain parser reads pass.json (boardingPass/eventTicket/coupon/generic/storeCard, front and back fields, barcode, relevant/expiration dates, colours, organisation, logo text)
- Trust is manifest-only: VerifiedManifest when a signature file is present and every manifest.json SHA-1 matches the file bytes, otherwise UnsignedOrInvalid. The Apple certificate chain is never verified and the UI badge says so
- Room Pass rows (serial + passTypeIdentifier unique), list grouped by kind with upcoming relevant dates first, detail with large ZXing barcode/QR, expired styling, share of the original file, delete that also removes the stored file
**Architecture / data-flow:** `MainActivity` VIEW/SEND intents and the picker (owned in `Navigation`) queue URIs on `platform/WalletViewModel`; `data/PkPassFiles` reads and unzips the bundle, `domain/PkPassParser` parses and verifies it purely, and `data/WalletRepository` stores the row over Room. `ui/` list/detail/delete-dialog screens are stateless over the ViewModel flows.
**Entry points + reading order:** `Route` (`PassList` / `PassDetail(id)` / `DeletePass(id)`) → `MainActivity.kt` → `Navigation.kt` → `platform/WalletViewModel.kt` → `data/PkPassFiles.kt` → `domain/PkPassParser.kt`.
**Gotchas:**
- Never claim Apple signature verification: no certificate chain is checked, only manifest SHA-1 hashes plus the presence of a signature file
- Phone and tablet only; a watch experience is a follow-up and is not mentioned in the phone UI

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the wallet UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry + navigation
- com/vayunmathur/wallet/MainActivity.kt
- com/vayunmathur/wallet/Navigation.kt
- com/vayunmathur/wallet/Route.kt
### domain/ — pure pkpass model (no Android)
- com/vayunmathur/wallet/domain/PkPass.kt
- com/vayunmathur/wallet/domain/PkPassParser.kt
### data/ — Room store + bundle files
- com/vayunmathur/wallet/data/Pass.kt
- com/vayunmathur/wallet/data/PassDatabase.kt
- com/vayunmathur/wallet/data/WalletRepository.kt
- com/vayunmathur/wallet/data/PkPassFiles.kt
### platform/ — ViewModel
- com/vayunmathur/wallet/platform/WalletViewModel.kt
### ui/ — list, detail, barcode, delete dialog
- com/vayunmathur/wallet/ui/PassListScreen.kt
- com/vayunmathur/wallet/ui/PassDetailScreen.kt
- com/vayunmathur/wallet/ui/PassBarcode.kt
- com/vayunmathur/wallet/ui/DeletePassDialog.kt

## Verify (this module only)
```
./gradlew :wallet:compileDevKotlin :wallet:testDevUnitTest :wallet:lint :wallet:lintVitalRelease :wallet:checkMetadata
```
