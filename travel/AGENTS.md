# AGENTS.md — travel/ (':travel')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `travel/` + allowed shared modules. Do not root-scan.

_Install: ./install travel (dev by default)._
- Gradle: :travel / dir: travel/
- Package roots present: ui, data, domain, intents, network, platform
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:network, :library:image, :library:xr
- Metadata: metadata_data/travel.md (present)
- Rust: no / screenshotTest: yes

### Relay server note (backend, outside this repo)
`travel` does not use the relay directly, and `networkSecurity` pins `api.maproj.org` (Cloudflare `TrustTier.FIRST_PARTY`) plus `api.stripe.com` (DigiCert `TrustTier.STRIPE`). Server checkout: `../location_share_server` (sibling of this repo root, `C:\Users\Vayun\Documents\code\location_share_server`). Full details: root `AGENTS.md` → "Backend server (outside this repo)".

## Overview
**Purpose:** Flight + hotel booking — search/comparison, seat maps, ancillaries/offers, trip management with in-app card payment; trips persist on-device so plans stay readable offline.
**Key features:**
- Flight search form (one-way / round-trip) → results → offer review → passengers → trip → ancillaries → payment sheet → confirm → confirmation; cancel/manage on booked trips (online changes are not offered — server sends `canChange=false`)
- Round-trip step-by-step (grouped on-device); stays search → detail → guests → payment sheet → confirm → confirmation; seat-map picker
- Wallet pass export: confirmed/partial trips with a booking reference export an unsigned .pkpass (flights `boardingPass`, stays `generic`) from order detail / flight confirmation via "Add to Wallet"; `ACTION_VIEW` (`application/vnd.apple.pkpass`) falls back to a share chooser, with messenger feedback. No seat/gate fields are emitted (no such data exists on booked-trip/order models), and passes have no `signature` entry, so wallets mark them Unverified
- `data/` Room (trips, local booking profiles, frequent-flyer, recent searches) + `domain/` on-device grouping/status + `network/` trip/stays DTOs + APIs
**Architecture / data-flow:** `ui/` search/results/booking pages → `platform/TravelViewModel` (+ `TravelUiContract`/`TravelUiState`, per-area `Travel*Ops`) → `domain/` grouping + `data/TravelRepository` over Room + `network/TravelApi`/`StaysApi`; booked trips stay readable from Room when offline. `Navigation` starts on `Route.Loading` (`rememberLoadingNavBackStack` + `LoadingPage()`) until `TravelViewModel.hasLoaded` flips true after the initial `recentSearches` Room emission (even when empty), then resolves to `Route.FlightsHome` while keeping the home chrome and bottom bar visible on `ui/TravelLoadingScreen`. Secondary tables (`bookedTrips`, `frequentFlyers`, `customers`) hydrate on demand behind per-store loaded flags (`hasLoadedTrips`, `hasLoadedFrequentFlyers`, `hasLoadedCustomers`), which `TripsScreen` and `SettingsScreen` use to gate their empty states. Every `*Page` is a thin binder over a stateless `*Screen` (state + `*Actions` from `platform/TravelUiContract.kt`), which is what `src/screenshotTest` renders.
**Entry points + reading order:** `MainActivity.kt` → `Navigation.kt` → `ui/TravelLoadingScreen.kt` → `ui/HomePage.kt` → `ui/HomeScreen.kt` → `ui/FlightSearchForm.kt` → `platform/TravelViewModel.kt` → `platform/TravelSearchOps.kt` → `network/TravelApi.kt`.
- OpenAssistant read via `intents/GetTripsIntent` (`travel_get_trips`): stored trips as summaries only (name, dates, status, destination count), provider-capped at 10, behind the signature `ACCESS_TRAVEL` permission; no traveller, reference or cost data crosses
**Gotchas:**
- Dialogs are routes: `Route.DatePickerDialog`/`DateRangeDialog`/`PassengerPickerDialog` (`DialogPage()` entries in `Navigation.kt`, stateless contents in `ui/dialogs/`, results via the nav result registry under the caller's key). `DateField`/`DateRangeFields`/`PassengerField` push them; never gate a picker on `remember` show-state
- Booking is money-moving — price/availability must be re-confirmed server-side before payment, never trusted from cached offers
- Offline readability is a feature (stored trips), offline booking is not — gate write paths on connectivity
- Payment: `POST /trips/:id/checkout` returns a payment-intent `clientSecret` + `publishableKey` (the provider's processor account, per environment); present it with `platform/StripeCheckout.kt`, then `POST /trips/:id/confirm` books it. Never book before the sheet reports Completed

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`, inside the existing `OfflineAware` host: on headsets with spatial UI the travel UI renders in a spatial panel; everywhere else it renders directly, unchanged. This module has no watch or TV routing, so no other entry path is affected.

## Key files
### Root — entry + navigation
- com/vayunmathur/travel/MainActivity.kt
- com/vayunmathur/travel/Navigation.kt
- com/vayunmathur/travel/Route.kt
### data/ — Room trips + profiles
- com/vayunmathur/travel/data/TravelDatabase.kt
- com/vayunmathur/travel/data/TravelRepository.kt
- com/vayunmathur/travel/data/BookedTrip.kt
- com/vayunmathur/travel/data/Customer.kt
- com/vayunmathur/travel/data/FrequentFlyer.kt
- com/vayunmathur/travel/data/RecentSearch.kt
### domain/ — on-device offer + trip logic
- com/vayunmathur/travel/domain/OfferGrouping.kt
- com/vayunmathur/travel/domain/TripStatus.kt
- com/vayunmathur/travel/domain/Pkpass.kt — pure Wallet pass builder: `passJson`/`buildPkpass` (deterministic unsigned zip: `pass.json` + SHA-1 `manifest.json`, fixed entry timestamps), `isEligible` gate, covered by `PkpassTest`
### intents/ — assistant IPC
- com/vayunmathur/travel/intents/GetTripsIntent.kt — `travel_get_trips` over `TravelRepository.getAllBookedTrips`
- com/vayunmathur/travel/intents/TripSummaries.kt — validated window/limit (max 10), summary mapping + destination count
### platform/ — in-app card payment (native Compose card sheet via `:library:ui` + `:library:network` `StripeClient`)
- com/vayunmathur/travel/platform/StripeCheckout.kt
### network/ — airline + stays APIs
- com/vayunmathur/travel/network/TravelApi.kt
- com/vayunmathur/travel/network/OfferDto.kt
- com/vayunmathur/travel/network/OrderDto.kt
- com/vayunmathur/travel/network/ManageDto.kt
- com/vayunmathur/travel/network/AirlineDto.kt
- com/vayunmathur/travel/network/AncillaryDto.kt
- com/vayunmathur/travel/network/PlaceDto.kt
- com/vayunmathur/travel/network/StaysApi.kt
- com/vayunmathur/travel/network/StaysDto.kt
### platform/ — ViewModel + booking ops
- com/vayunmathur/travel/platform/TravelViewModel.kt
- com/vayunmathur/travel/platform/TravelUiContract.kt
- com/vayunmathur/travel/platform/TravelUiState.kt
- com/vayunmathur/travel/platform/TravelSearchOps.kt
- com/vayunmathur/travel/platform/TravelBookingOps.kt
- com/vayunmathur/travel/platform/TravelOrderOps.kt
- com/vayunmathur/travel/platform/TravelCustomerOps.kt
- com/vayunmathur/travel/platform/TravelStayOps.kt
- com/vayunmathur/travel/platform/ContactAutofill.kt
- com/vayunmathur/travel/platform/StripeCheckout.kt
- com/vayunmathur/travel/platform/AppBackupAgent.kt — platform backup: `SqlCipherDbCodec` export/re-encrypt of `travel-db` (`travelDbConfigs` in `data/TravelDatabase.kt`) + `datastore_default`; raw DB/`secure_prefs` excluded in `res/xml/data_extraction_rules.xml`
- com/vayunmathur/travel/platform/WalletPassResult.kt — `exportWalletPass` (suspend): writes the .pkpass under `cacheDir/pkpass/` on `Dispatchers.IO`, opens it via the manifest FileProvider (`@xml/file_paths`, scoped `cache-path` `pkpass/`) with `ACTION_VIEW` and `ExternalIntents.shareFile` fallback on `Dispatchers.Main`
### ui/ — loading, search, results, booking, trips, stays
- com/vayunmathur/travel/ui/TravelLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (top app bar, settings action, bottom nav bar with Flights selected, scaffold refresh indicator, clean empty body)
- com/vayunmathur/travel/ui/TravelNavigationEntries.kt — dialog route entries (`DatePickerDialog`, `DateRangeDialog`, `PassengerPickerDialog`) registered by `Navigation`
- com/vayunmathur/travel/ui/AncillariesRows.kt — baggage stepper, extra service toggle, seat-maps pending card, and extras summary rows for `AncillariesScreen`
- com/vayunmathur/travel/ui/HomePage.kt
- com/vayunmathur/travel/ui/FlightSearchForm.kt
- com/vayunmathur/travel/ui/FlightResultsPage.kt
- com/vayunmathur/travel/ui/OfferReviewPage.kt
- com/vayunmathur/travel/ui/PartialOffersPages.kt
- com/vayunmathur/travel/ui/PassengersPage.kt
- com/vayunmathur/travel/ui/PassengersFields.kt
- com/vayunmathur/travel/ui/PaymentPage.kt
- com/vayunmathur/travel/ui/SeatMapPage.kt
- com/vayunmathur/travel/ui/AncillariesPage.kt
- com/vayunmathur/travel/ui/ConfirmationPage.kt
- com/vayunmathur/travel/ui/OrderDetailPage.kt
- com/vayunmathur/travel/ui/ChangePage.kt
- com/vayunmathur/travel/ui/CancellationPage.kt
- com/vayunmathur/travel/ui/TripsPage.kt
- com/vayunmathur/travel/ui/StaySearchForm.kt
- com/vayunmathur/travel/ui/StayResultsScreen.kt
- com/vayunmathur/travel/ui/StayDetailPage.kt
- com/vayunmathur/travel/ui/StayGuestsPage.kt
- com/vayunmathur/travel/ui/StayConfirmationPage.kt
- com/vayunmathur/travel/ui/StaysPages.kt
- com/vayunmathur/travel/ui/StayLabels.kt
- com/vayunmathur/travel/ui/SettingsPage.kt
- com/vayunmathur/travel/ui/Common.kt
- com/vayunmathur/travel/ui/TravelFormat.kt
- Stateless `*Screen` slices beside their `*Page` binders: HomeScreen, OfferReviewScreen, OutboundSelectScreen, FareSelectScreen, AncillariesScreen, PassengersScreen, PaymentScreen, ConfirmationScreen, CancellationScreen, ChangeScreen, StayDetailScreen, StayGuestsScreen, StayConfirmationScreen, TripsScreen, SettingsScreen (plus FlightResultsScreen, SeatMapScreen, OrderDetailScreen, StayResultsScreen)
- com/vayunmathur/travel/ui/dialogs/DatePickerDialogContent.kt
- com/vayunmathur/travel/ui/dialogs/DateRangeDialogContent.kt
- com/vayunmathur/travel/ui/dialogs/PassengerPickerDialogContent.kt
- screenshotTest `ui/MetadataPreviews.kt` — one deterministic capture per `Route` leaf (`1-flights-home` … `20-settings`, `21-date-picker-dialog`, `22-date-range-dialog`, `23-passenger-picker-dialog`, `24-flight-results-expanded`, `25-loading`)

## Verify (this module only)
```
./gradlew :travel:compileDevKotlin
./gradlew :travel:testDevUnitTest
./gradlew :travel:lint
./gradlew :travel:lintVitalRelease
./gradlew :travel:checkMetadata
```
