# AGENTS.md — fooddelivery/ (':fooddelivery')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `fooddelivery/` + allowed shared modules. Do not root-scan.

_Install: ./install fooddelivery (dev by default)._
- Gradle: :fooddelivery / dir: fooddelivery/
- Package roots present: ui, data, domain, platform, network, intents, notifications
- Entry files: MainActivity.kt + platform/AppInit.kt + platform/FoodDeliveryViewModel.kt + Route.kt + Navigation.kt (Loading startup route + 4 tab routes + detail/dialog routes)
- Deps: :library:image, :library:map, :library:network, :library:xr, androidx.browser
- Metadata: metadata_data/fooddelivery.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Open-source food-delivery client over the first-party UCP-canonical food proxy (`https://api.maproj.org/food/v1/*`) — restaurant discovery, menu customization with modifiers and kitchen notes, hosted checkout handoff, and live order tracking with zero in-app card handling or user accounts.
**Key features:**
- Strictly first-party network lock (`allowFirstParty("api.maproj.org", "data.maproj.org")`, OS-enforced `network_security_config.xml`): all restaurant search, menus, dish modifiers, checkout session creation, order status polling, and proxied imagery go through `api.maproj.org`; vector map tiles come from `data.maproj.org`.
- Four top-level tabs (**Discover**, **Cart**, **Orders**, **Location**): local saved delivery addresses in `data/AddressStore`, single-establishment cart in `data/CartStore`, local order history in `data/OrderStore`, all owned by `data/FoodPrefs`.
- Hosted checkout handoff: `POST /food/v1/checkout-sessions` returns authoritative minor-unit `totals[]` and a `continueUrl`, which opens externally via a validated public `https://` Custom Tab / browser (`platform/BrowserHandoff` -> `ExternalIntents.launch`).
- Adaptive phone/tablet/desktop layouts: multi-column restaurant, menu, and orders grids (`adaptiveGridCells` + `paneContentMargin`), two-column cart and checkout layouts on `Expanded` widths, side-by-side map + tracking panel on `Expanded` or compact-height windows, and `DesktopMaxWidthContainer` on single-column screens.
- Live order tracking in `notifications/OrderTrackingService` + `notifications/OrderLiveUpdate` (`"Order updates"` channel) polling `GET /food/v1/orders/{sessionId}/status` independently of the UI process.
- Signature-guarded assistant intents in `intents/` (`OrderLookupIntent`, `FindRestaurantsIntent`, `GetMenuIntent`, `GetCartIntent`, `SetCartIntent`, `PrepareOrderIntent`, `GetOrdersIntent`) over `intents/FoodAssistantBackend` and `intents/OrderLookupContract`.
**Architecture / data-flow:** `ui/` flow screens → `platform/AppInit`-wired state (`data/FoodPrefs`, `data/CartStore`, `data/AddressStore`, `data/OrderStore`) → `network/FoodBackend` (`https://api.maproj.org/food/v1/*`); external checkout and tracking links open via `platform/BrowserHandoff` after `domain/ExternalUrls.httpsUrl` validation.
**Entry points + reading order:** `platform/AppInit.kt` → `MainActivity.kt` → `Navigation.kt` → `ui/HomeScreen.kt` → `ui/RestaurantScreen.kt` → `ui/CartScreen.kt` → `ui/CheckoutScreen.kt` → `network/FoodBackend.kt`.
**Gotchas:**
- Never add third-party hosts to `networkSecurity`: `:fooddelivery` is locked strictly to `api.maproj.org` and `data.maproj.org`; hosted checkout and merchant live-tracking pages always open externally via `BrowserHandoff.openExternalHttps`.
- Tracking must survive the app being killed; keep status polling in `notifications/OrderTrackingService`, not the ViewModel.
- Assistant intents never call `createCheckoutSession`; `PrepareOrderIntent` prices the local cart and hands off via `fooddelivery://checkout`.

## Key files
### Root + platform/ — app init, startup state, deep links, and external handoff
- com/vayunmathur/fooddelivery/MainActivity.kt
- com/vayunmathur/fooddelivery/Route.kt — `Route.Loading` startup route, four tab routes, pushed detail routes, and dialog routes
- com/vayunmathur/fooddelivery/Navigation.kt — `MainNavigation` host delegating to `ui/NavigationEntries.kt`
- com/vayunmathur/fooddelivery/platform/AppInit.kt — default remote `ImageLoader` initialization (TLS pinning for `api.maproj.org` and `data.maproj.org` is OS-enforced via `network_security_config.xml`)
- com/vayunmathur/fooddelivery/platform/BrowserHandoff.kt — validated public `https://` Custom Tab / browser launcher via `ExternalIntents.launch`
- com/vayunmathur/fooddelivery/platform/DeepLinks.kt — validated parsers for notification tracking extras, `fooddelivery://restaurant/<id>`, and `fooddelivery://checkout`
- com/vayunmathur/fooddelivery/platform/FoodDeliveryViewModel.kt — owns startup local-state hydration (`hasLoaded: StateFlow<Boolean>` across `AppInit`, `CartStore`, `AddressStore`, `OrderStore`) and session cart state
- com/vayunmathur/fooddelivery/platform/NavigationHelpers.kt
### network/ — first-party UCP food proxy client
- com/vayunmathur/fooddelivery/network/FoodBackend.kt — `FoodBackend` interface, `FoodHttpBackend` (`https://api.maproj.org/food/v1/*`), and typed `FoodError` envelope mapping
- com/vayunmathur/fooddelivery/network/FoodDtos.kt — wire DTOs for search, establishments, dish modifiers, checkout sessions, and order status
### domain/ — pure business rules
- com/vayunmathur/fooddelivery/domain/ExternalUrls.kt — strict public `https://` URL validator
- com/vayunmathur/fooddelivery/domain/ModifierValidation.kt — pure modifier group validation and minor-unit line pricing
- com/vayunmathur/fooddelivery/domain/MoneyFormat.kt — integer minor-unit cents formatter
### data/ — preferences, cart, addresses, orders, models
- com/vayunmathur/fooddelivery/data/FoodPrefs.kt — sole SharedPreferences owner with corruption recovery
- com/vayunmathur/fooddelivery/data/CartStore.kt
- com/vayunmathur/fooddelivery/data/AddressStore.kt
- com/vayunmathur/fooddelivery/data/OrderStore.kt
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
### ui/ — discover, menu, cart, checkout, orders, location
- com/vayunmathur/fooddelivery/ui/FoodDeliveryApp.kt
- com/vayunmathur/fooddelivery/ui/FoodDeliveryLoadingScreen.kt
- com/vayunmathur/fooddelivery/ui/FoodDeliveryTabs.kt
- com/vayunmathur/fooddelivery/ui/NavigationEntries.kt
- com/vayunmathur/fooddelivery/ui/HomeScreen.kt
- com/vayunmathur/fooddelivery/ui/HomeContent.kt
- com/vayunmathur/fooddelivery/ui/RestaurantScreen.kt
- com/vayunmathur/fooddelivery/ui/RestaurantContent.kt
- com/vayunmathur/fooddelivery/ui/RestaurantSections.kt
- com/vayunmathur/fooddelivery/ui/CartScreen.kt
- com/vayunmathur/fooddelivery/ui/CheckoutScreen.kt
- com/vayunmathur/fooddelivery/ui/CheckoutBody.kt
- com/vayunmathur/fooddelivery/ui/CheckoutNotificationPermissionEffect.kt
- com/vayunmathur/fooddelivery/ui/CheckoutSections.kt
- com/vayunmathur/fooddelivery/ui/CheckoutTotals.kt
- com/vayunmathur/fooddelivery/ui/OrdersScreen.kt
- com/vayunmathur/fooddelivery/ui/OrdersScreenSection.kt
- com/vayunmathur/fooddelivery/ui/OrderTrackingScreen.kt
- com/vayunmathur/fooddelivery/ui/OrderTrackingContent.kt
- com/vayunmathur/fooddelivery/ui/OrderTrackingMap.kt
- com/vayunmathur/fooddelivery/ui/AccountScreen.kt
- com/vayunmathur/fooddelivery/ui/AccountContent.kt
- com/vayunmathur/fooddelivery/ui/AccountAddresses.kt
- com/vayunmathur/fooddelivery/ui/AddressFormCard.kt
- com/vayunmathur/fooddelivery/ui/DialogEntries.kt
- com/vayunmathur/fooddelivery/ui/dialogs/ModifierDialog.kt
- com/vayunmathur/fooddelivery/ui/dialogs/PendingCartDialog.kt

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `FoodDeliveryApp` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the food-delivery UI renders in a spatial panel; everywhere else it renders directly, unchanged.

## Screenshot coverage + dialog routes
Dialogs are `Route` destinations (`ModifierPickerDialog`, `PendingCartDialog` — `DialogPage()` entries in `ui/DialogEntries.kt`, identity in route args), never `show…`/pending-target state in a screen. Each route has a capture in `src/screenshotTest` named `<n>-<route-key>`; the fatal `RouteScreenshotCoverage` lint enforces route→capture mapping. Search on Discover and menu filtering on Restaurant live in the scaffold's `search` slot.

## Verify (this module only)
```
./gradlew :fooddelivery:metadata -PformFactor=phone
./gradlew :fooddelivery:testDevUnitTest -PformFactor=phone
./gradlew :fooddelivery:lint :fooddelivery:lintVitalRelease :fooddelivery:detekt -PformFactor=phone
./gradlew :checkMetadata -PformFactor=phone
```
