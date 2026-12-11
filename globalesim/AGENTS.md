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
- Anonymous account (client-minted UUIDv4, no PII). The account id is the only credential and is shown as the "SIM ID": Copy SIM ID on the old phone (sensitive clipboard), Claim on a phone without an eSIM
- Rate catalog (server-scaled to the wallet's face value), Stripe card and NOWPayments crypto (+5%) top-ups, $5–$20 per payment
- One-tap install via the standard `https://esimsetup.android.com/esim_qrcode_provisioning?carddata=LPA:1$<smdp>$<code>` link (unpinned `ACTION_VIEW`, raw carddata validated against whitespace/control/query-injection characters and guarded against `ActivityNotFoundException` / `SecurityException`)
**Architecture / data-flow:** `ui/` screens → `platform/EsimViewModel` (single `EsimUiState`) → `network/EsimApi` (own `/esim/v1/*` on api.maproj.org, `TrustBundle.FIRST_PARTY`) with pure `domain/QuoteMath`, `domain/CheckoutUrls`, `domain/EsimActivationCode`, and `data/GlobalEsimPrefs` (sole preferences owner for the `esim_account` DataStore and Stripe key cache, with corruption recovery). The reseller vendor is server-only (`location_share_server/src/handlers/esim*.rs`) and never named here.
**Entry points + reading order:** `Route.Loading` (startup hold via `rememberLoadingNavBackStack` + `TabbedPagerScaffold(..., loadingRoute = Route.Loading)` until `EsimViewModel.hasLoaded` flips true after initial `GlobalEsimPrefs` load) → `Route.Purchase` / `Route.Pricing` (sibling tab routes) → `MainActivity.kt` → `Navigation.kt` → `platform/EsimViewModel.kt` → `network/EsimApi.kt`.
**Adaptive layouts & security:**
- `HomeScreen` constrains content with `DesktopMaxWidthContainer` on compact/medium windows and switches to a two-column layout (`960dp` max width) on expanded tablet/desktop windows. `PricingScreen` renders a single-column `LazyListScaffold` on phones and an adaptive multi-column `LazyVerticalGrid` (`280dp` minimum cell) on medium/expanded windows. `CardPaymentSheet` caps form width at `560dp`.
- `android:allowBackup="false"` and deny-all `res/xml/data_extraction_rules.xml` keep the anonymous account id and cached preferences off cloud backup and implicit device transfer.
- Payment card fields (`CardPaymentSheet`), SIM ID claim input (`ClaimCard`), and raw Stripe `client_secret` (`CardPaymentHost` saves only a SHA-256 fingerprint) never enter Android `SavedState`. Sensitive DTOs, `ValidCard`, and `EsimUiState` redact secrets in `toString()`, and `Log` error logging records only status codes or exception class names.
**Gotchas:**
- After any payment the ViewModel polls `/status` until the wallet rises (server-owned pending checkout + `pending_credit_cents` keep it going); pull-to-refresh reloads status on Purchase and rates on Pricing
- One open crypto checkout per account, owned by the server, validated to `https://` via `sanitizeCheckoutUrl`, and restored from `/status`
- Card payments use the app's own `CardPaymentSheet` confirmed via activity-registered `PaymentLauncher` (`CardPaymentHost` confirms each client secret once across recreation using its SHA-256 fingerprint and clears on done/cancel)
- ViewModel messages are shown once by the tab host in `Navigation.kt`, not by the screens
- Never log the account id / SIM ID, LPA activation codes, or payment secrets; the clipboard copy is flagged sensitive
- Install shows no QR/code — same-phone QR is unscannable; direct LPA handoff only

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the globalesim UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Key files
### Root — entry + navigation
- com/vayunmathur/globalesim/MainActivity.kt
- com/vayunmathur/globalesim/Navigation.kt
- com/vayunmathur/globalesim/Route.kt
### data/ — local stores
- com/vayunmathur/globalesim/data/GlobalEsimPrefs.kt — sole DataStore/SharedPreferences owner with corruption recovery
- com/vayunmathur/globalesim/data/AnonymousIdStore.kt — account id facade over `GlobalEsimPrefs`
- com/vayunmathur/globalesim/data/StripeKeyStore.kt — Stripe publishable key cache facade over `GlobalEsimPrefs`
### domain/ — pure logic (no Android)
- com/vayunmathur/globalesim/domain/QuoteMath.kt — payment bounds, cents formatting/parsing
- com/vayunmathur/globalesim/domain/CardValidation.kt — pure PAN/expiry/CVC validation (`ValidCard` redacts `toString()`)
- com/vayunmathur/globalesim/domain/CheckoutUrls.kt — HTTPS upgrade and web-URL validation (`sanitizeCheckoutUrl`)
- com/vayunmathur/globalesim/domain/EsimActivationCode.kt — SGP.22 LPA code normalization and character validation
### network/ — storefront API client
- com/vayunmathur/globalesim/network/EsimApi.kt — BASE_URL + url(path) + NetworkClient calls
- com/vayunmathur/globalesim/network/EsimDtos.kt — generic DTOs only, no vendor strings, sensitive fields redacted in `toString()`
### platform/ — ViewModel & launchers
- com/vayunmathur/globalesim/platform/EsimViewModel.kt
- com/vayunmathur/globalesim/platform/CheckoutLauncher.kt — validated HTTPS checkout launch guarded against ActivityNotFoundException/SecurityException
### ui/ — one public @Composable per file
- com/vayunmathur/globalesim/ui/GlobalEsimLoadingScreen.kt — startup `Route.Loading` screen keeping the Purchase top app bar inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` over a clean empty body
- com/vayunmathur/globalesim/ui/HomeScreen.kt — Purchase tab (adaptive single/two-column layout, balance, top-up, install, Copy SIM ID / Claim)
- com/vayunmathur/globalesim/ui/ProfileStatusCard.kt — status card for setup terms, provisioning progress, and live balance summary
- com/vayunmathur/globalesim/ui/PricingScreen.kt — Pricing tab (searchable rate catalog: phone list + medium/expanded adaptive grid with pull-to-refresh)
- com/vayunmathur/globalesim/ui/CountryRateCard.kt — expandable per-country rate and carrier breakdown card
- com/vayunmathur/globalesim/ui/TopUpCard.kt — custom USD amount + Card / Crypto (+5%) top-up buttons
- com/vayunmathur/globalesim/ui/ClaimCard.kt — claim an existing eSIM by SIM ID (in-memory only)
- com/vayunmathur/globalesim/ui/CardPaymentHost.kt — PaymentLauncher confirmation orchestration
- com/vayunmathur/globalesim/ui/CardPaymentSheet.kt — app-themed card entry bottom sheet (in-memory only, width-capped)

## Verify (this module only)
```
./gradlew :globalesim:compileDevKotlin :globalesim:lint :globalesim:lintVitalRelease :globalesim:testDevUnitTest :globalesim:detekt :globalesim:ktlintCheck
```
