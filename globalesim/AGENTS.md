# AGENTS.md — globalesim/ (':globalesim')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `globalesim/` + allowed shared modules. Do not root-scan.

_Install: ./install globalesim (dev by default)._
- Gradle: :globalesim / dir: globalesim/
- Package roots present: ui, data, domain, platform, network
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:network, :library:log, :library:ui (via conventions), :library:xr, androidx.datastore.preferences, stripe-android
- Metadata: metadata_data/globalesim.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Travel data eSIM storefront. One global eSIM per anonymous account — top up USD credit, data deducts at the local per-country rate. Credit never expires.
**Key features:**
- Pay-first: no eSIM until the first top-up ($5 min, card or crypto); the server keeps a $3 setup fee and funds the rest
- Anonymous account (client-minted UUIDv4, no PII). The account id is the only credential and is shown as the "SIM ID": Copy SIM ID on the old phone, Claim on a phone without an eSIM
- Rate catalog (server-scaled to the wallet's face value), Stripe card and NOWPayments crypto (+5%) top-ups, $5–$20 per payment
- One-tap install via the standard `https://esimsetup.android.com/esim_qrcode_provisioning?carddata=LPA:1$<smdp>$<code>` link (unpinned ACTION_VIEW, raw carddata)
**Architecture / data-flow:** `ui/` screens → `platform/EsimViewModel` (single `EsimUiState`) → `network/EsimApi` (own `/esim/v1/*` on api.maproj.org, FIRST_PARTY) with pure `domain/QuoteMath` and `data/AnonymousIdStore` (DataStore UUID). The reseller vendor is server-only (`location_share_server/src/handlers/esim*.rs`) and never named here.
**Entry points + reading order:** `Route.Loading` (startup hold via `rememberLoadingNavBackStack` + `TabbedPagerScaffold(..., loadingRoute = Route.Loading)` until `EsimViewModel.hasLoaded` flips true after initial `AnonymousIdStore` load) → `Route.Purchase` / `Route.Pricing` (sibling tab routes) → `MainActivity.kt` → `Navigation.kt` → `platform/EsimViewModel.kt` → `network/EsimApi.kt`.
**Gotchas:**
- After any payment the ViewModel polls `/status` until the wallet rises (server-owned pending checkout + `pending_credit_cents` keep it going); pull-to-refresh reloads status on Purchase and rates on Pricing
- One open crypto checkout per account, owned by the server and restored from `/status`
- Card payments use the app's own `CardPaymentSheet` confirmed via activity-registered `PaymentLauncher` (`CardPaymentHost` confirms each client secret once across recreation and clears on done/cancel)
- ViewModel messages are shown once by the tab host in `Navigation.kt`, not by the screens
- Never log the account id / SIM ID; the clipboard copy is flagged sensitive
- Install shows no QR/code — same-phone QR is unscannable; direct LPA handoff only

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the globalesim UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry + navigation
- com/vayunmathur/globalesim/MainActivity.kt
- com/vayunmathur/globalesim/Navigation.kt
- com/vayunmathur/globalesim/Route.kt
### data/ — local stores
- com/vayunmathur/globalesim/data/AnonymousIdStore.kt
- com/vayunmathur/globalesim/data/StripeKeyStore.kt
### domain/ — pure logic (no Android)
- com/vayunmathur/globalesim/domain/QuoteMath.kt — payment bounds, cents formatting/parsing
- com/vayunmathur/globalesim/domain/CardValidation.kt — pure PAN/expiry/CVC validation
- com/vayunmathur/globalesim/domain/CheckoutUrls.kt
- com/vayunmathur/globalesim/domain/EsimActivationCode.kt
### network/ — storefront API client
- com/vayunmathur/globalesim/network/EsimApi.kt — BASE_URL + url(path) + NetworkClient calls
- com/vayunmathur/globalesim/network/EsimDtos.kt — generic DTOs only, no vendor strings
### platform/ — ViewModel
- com/vayunmathur/globalesim/platform/EsimViewModel.kt
### ui/ — one public @Composable per file
- com/vayunmathur/globalesim/ui/GlobalEsimLoadingScreen.kt — startup `Route.Loading` screen keeping the Purchase top app bar inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` over a clean empty body
- com/vayunmathur/globalesim/ui/HomeScreen.kt — Purchase tab (balance, top-up, install, Copy SIM ID / Claim)
- com/vayunmathur/globalesim/ui/PricingScreen.kt — Pricing tab (searchable expandable rates with pull-to-refresh)
- com/vayunmathur/globalesim/ui/TopUpCard.kt — custom USD amount + Card / Crypto (+5%) top-up buttons
- com/vayunmathur/globalesim/ui/ClaimCard.kt — claim an existing eSIM by SIM ID
- com/vayunmathur/globalesim/ui/CardPaymentHost.kt — PaymentLauncher confirmation orchestration
- com/vayunmathur/globalesim/ui/CardPaymentSheet.kt — app-themed card entry bottom sheet

## Verify (this module only)
```
./gradlew :globalesim:compileDevKotlin
./gradlew :globalesim:lint
./gradlew :globalesim:testDevUnitTest
```
