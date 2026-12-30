# AGENTS.md — fooddelivery/ (':fooddelivery')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `fooddelivery/` + allowed shared modules. Do not root-scan.

_Install: ./install fooddelivery (dev by default)._
- Gradle: :fooddelivery / dir: fooddelivery/
- Package roots present: ui, data, platform, network, intents, notifications
- Entry files: MainActivity.kt + platform/AppInit.kt + platform/FoodDeliveryViewModel.kt + Route.kt + Navigation.kt (Loading startup route + tab routes + detail/dialog routes)
- Deps: :library:image, :library:map, :library:network, :library:xr
- Metadata: metadata_data/fooddelivery.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** US-only food-delivery client — restaurant browse, cart + Stripe checkout (pickup/delivery, tips, promos), live order tracking, deals/loyalty. Requires internet throughout.
**Key features:**
- Home/deals → restaurant → cart → checkout → success flow with modifier dialogs and totals; account addresses/auth/profile
- Adaptive phone/tablet/desktop layouts: multi-column restaurant, deals, menu, and orders grids (`adaptiveGridCells` + `paneContentMargin`), two-column cart/checkout/account layouts on `Expanded` widths, side-by-side map + tracking panel on `Expanded` or compact-height windows, and `DesktopMaxWidthContainer` on single-column screens
- `data/CartStore`, `data/AddressStore`, and `data/CheckoutDraftStore` client state over `network/Bites*` clients (`TrustBundle.STANDARD`, Keystore-sealed auth token via `platform/TokenSealer`); order tracking in `notifications/` (live update + foreground tracking service)
- Signature-guarded assistant intents in `intents/` (`OrderLookupIntent`, `FindRestaurantsIntent`, `GetMenuIntent`, `GetCartIntent`, `SetCartIntent`, `PrepareOrderIntent`, `GetOrdersIntent`) over `intents/FoodAssistantBackend` and `intents/OrderLookupContract`
**Architecture / data-flow:** `ui/` flow screens → `platform/AppInit`-wired state (`data/CartStore`, `data/AddressStore`, `data/CheckoutDraftStore`) → `network/Bites*` backend; tracking runs in `notifications/OrderTrackingService` independent of the UI process.
**Entry points + reading order:** `platform/AppInit.kt` → `MainActivity.kt` → `Navigation.kt` → `ui/HomeScreen.kt` → `ui/RestaurantScreen.kt` → `ui/CartScreen.kt` → `ui/CheckoutScreen.kt` → `network/BitesCore.kt`.
**Gotchas:**
- Payment confirmation runs through `:library:ui`'s native Compose `StripeCheckoutSheet` via `rememberStripeCheckout` bridged to `:library:network`'s `StripeClient` (`confirmCardPayment`, `checkPaymentIntentAfterRedirect`, and dev-only PaymentIntent amount cross-checks via `retrievePaymentIntent`) — card fields stay in transient `remember` state and client secrets never hit SavedState or logs
- OTP verification codes and auth session state stay in transient memory, never SavedState
- Tracking must survive the app being killed; keep it in `notifications/OrderTrackingService`, not the ViewModel

## Key files
### Root + platform/ — app init, startup state, deep links, and entry
- com/vayunmathur/fooddelivery/MainActivity.kt
- com/vayunmathur/fooddelivery/Route.kt — `Route.Loading` startup route, five tab routes, pushed detail routes, and dialog routes
- com/vayunmathur/fooddelivery/Navigation.kt — `MainNavigation` host delegating to `ui/NavigationEntries.kt`
- com/vayunmathur/fooddelivery/platform/AppInit.kt — off-main-thread trust bundle (`TrustBundle.STANDARD`), image fetcher, and Keystore-sealed token warm-up/clearing
- com/vayunmathur/fooddelivery/platform/DeepLinks.kt — validated parsers for notification tracking extras, `fooddelivery://restaurant/<id>`, `fooddelivery://checkout`, and email-verification links
- com/vayunmathur/fooddelivery/platform/FoodDeliveryViewModel.kt — owns startup local-state hydration (`hasLoaded: StateFlow<Boolean>` across `AppInit`, `CartStore`, `AddressStore`) and session cart state
- com/vayunmathur/fooddelivery/platform/NavigationHelpers.kt
- com/vayunmathur/fooddelivery/platform/TokenSealer.kt — AES-GCM AndroidKeyStore token sealing/unsealing
### network/ — backend clients
- com/vayunmathur/fooddelivery/network/BitesCore.kt — shared `NetworkClient` transport, single-flight token refresh, and envelope decoding
- com/vayunmathur/fooddelivery/network/BitesAuth.kt
- com/vayunmathur/fooddelivery/network/BitesMerchants.kt
- com/vayunmathur/fooddelivery/network/BitesOrders.kt
- com/vayunmathur/fooddelivery/network/BitesDeals.kt
- com/vayunmathur/fooddelivery/network/BitesCustomers.kt
- com/vayunmathur/fooddelivery/network/BitesRewards.kt
### data/ — cart, addresses, checkout drafts, models
- com/vayunmathur/fooddelivery/data/CartStore.kt
- com/vayunmathur/fooddelivery/data/AddressStore.kt
- com/vayunmathur/fooddelivery/data/CheckoutDraftStore.kt
- com/vayunmathur/fooddelivery/data/Models.kt
- com/vayunmathur/fooddelivery/data/OrderTimeParsing.kt
### intents/ — signature-guarded assistant & lookup contracts
- com/vayunmathur/fooddelivery/intents/OrderLookupContract.kt
- com/vayunmathur/fooddelivery/intents/OrderLookupIntent.kt
- com/vayunmathur/fooddelivery/intents/FoodAssistantBackend.kt
- com/vayunmathur/fooddelivery/intents/FindRestaurantsIntent.kt
- com/vayunmathur/fooddelivery/intents/GetMenuIntent.kt
- com/vayunmathur/fooddelivery/intents/GetCartIntent.kt
- com/vayunmathur/fooddelivery/intents/SetCartIntent.kt
- com/vayunmathur/fooddelivery/intents/PrepareOrderIntent.kt
- com/vayunmathur/fooddelivery/intents/GetOrdersIntent.kt
### notifications/ — live tracking
- com/vayunmathur/fooddelivery/notifications/OrderTrackingService.kt
- com/vayunmathur/fooddelivery/notifications/OrderLiveUpdate.kt
### ui/ — browse, cart, checkout, orders, account
- com/vayunmathur/fooddelivery/ui/FoodDeliveryApp.kt
- com/vayunmathur/fooddelivery/ui/FoodDeliveryLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (home chrome inside `FoodDeliveryTabs` with scaffold refresh indicator and clean empty body)
- com/vayunmathur/fooddelivery/ui/FoodDeliveryTabs.kt
- com/vayunmathur/fooddelivery/ui/NavigationEntries.kt — tab entries and pushed detail/dialog entries
- com/vayunmathur/fooddelivery/ui/HomeScreen.kt
- com/vayunmathur/fooddelivery/ui/HomeContent.kt
- com/vayunmathur/fooddelivery/ui/DealsScreen.kt
- com/vayunmathur/fooddelivery/ui/RestaurantScreen.kt
- com/vayunmathur/fooddelivery/ui/RestaurantContent.kt
- com/vayunmathur/fooddelivery/ui/RestaurantSections.kt
- com/vayunmathur/fooddelivery/ui/CartScreen.kt
- com/vayunmathur/fooddelivery/ui/CheckoutScreen.kt
- com/vayunmathur/fooddelivery/ui/CheckoutBody.kt — adaptive two-column / stacked checkout layout
- com/vayunmathur/fooddelivery/ui/CheckoutOrderContent.kt
- com/vayunmathur/fooddelivery/ui/CheckoutPlaceOrderCard.kt
- com/vayunmathur/fooddelivery/ui/CheckoutPricingEffect.kt
- com/vayunmathur/fooddelivery/ui/CheckoutNotificationPermissionEffect.kt
- com/vayunmathur/fooddelivery/ui/CheckoutSections.kt
- com/vayunmathur/fooddelivery/ui/CheckoutTotals.kt
- com/vayunmathur/fooddelivery/ui/CheckoutSuccess.kt
- com/vayunmathur/fooddelivery/ui/OrdersScreen.kt
- com/vayunmathur/fooddelivery/ui/OrdersScreenSection.kt
- com/vayunmathur/fooddelivery/ui/OrderTrackingScreen.kt
- com/vayunmathur/fooddelivery/ui/OrderTrackingContent.kt
- com/vayunmathur/fooddelivery/ui/OrderTrackingMap.kt — vector map and marker chrome for live tracking
- com/vayunmathur/fooddelivery/ui/AccountScreen.kt
- com/vayunmathur/fooddelivery/ui/AccountContent.kt — adaptive two-column / stacked account layout
- com/vayunmathur/fooddelivery/ui/AccountAuth.kt
- com/vayunmathur/fooddelivery/ui/AccountProfile.kt
- com/vayunmathur/fooddelivery/ui/AccountAddresses.kt
- com/vayunmathur/fooddelivery/ui/AddressFormCard.kt
- com/vayunmathur/fooddelivery/ui/EmailVerificationScreen.kt
- com/vayunmathur/fooddelivery/ui/DialogEntries.kt
- com/vayunmathur/fooddelivery/ui/dialogs/ModifierDialog.kt
- com/vayunmathur/fooddelivery/ui/dialogs/EditProfileDialog.kt
- com/vayunmathur/fooddelivery/ui/dialogs/DeleteAccountDialog.kt
- com/vayunmathur/fooddelivery/ui/dialogs/OrderFeedbackDialog.kt
- com/vayunmathur/fooddelivery/ui/dialogs/PendingCartDialog.kt

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `FoodDeliveryApp` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the food-delivery UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Screenshot coverage + dialog routes
Dialogs are `Route` destinations (`EditProfileDialog`, `DeleteAccountDialog`, `ModifierPickerDialog`, `PendingCartDialog`, `OrderFeedbackDialog` — `DialogPage()` entries in `ui/DialogEntries.kt`, identity in route args, results via `RESULT_*` keys), never `show…`/pending-target state in a screen. Each route has a capture in `src/screenshotTest` named `<n>-<route-key>`; the fatal `RouteScreenshotCoverage` lint enforces route→capture mapping. Menu search lives in the restaurant scaffold's `search` slot, not in the menu list.

## Verify (this module only)
```
./gradlew :fooddelivery:compileDevKotlin
./gradlew :fooddelivery:lint
./gradlew :fooddelivery:checkMetadata
```
