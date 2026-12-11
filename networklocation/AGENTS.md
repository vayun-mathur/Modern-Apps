# AGENTS.md — networklocation/ (':networklocation')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `networklocation/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> networklocation (release by default)._
- Gradle: :networklocation / dir: networklocation/
- Package roots present: data, domain, intents, platform, provider, service, telephony, ui
- Entry files: MainActivity.kt (database-setup + live-status UI), Route.kt, Navigation.kt + provider/LocationProviderImpl.kt (system provider entry)
- Deps: :library:locationprovider, :library:downloadservice, :library:xr
- Metadata: metadata_data/networklocation.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Privileged system network-location + geocoder provider — Wi-Fi/cell fixes without GPS and offline geocoding, solved on-device in Rust. Beacons never leave the phone; internet only for one-time offline-DB downloads.
**Key features:** `provider/LocationProviderImpl` serves system fixes from `provider/OfflineBeaconStore` (opened lazily on `Dispatchers.IO`) over `service/NetworkLocationService`; `service/GeocodeService` validates coordinates and bounded queries via `intents/ProviderIntentContract` and resolves offline lazily on binder threads; `provider/DatabaseStatusProvider` enforces `INSTALL_LOCATION_PROVIDER` (read & write) and system-UID caller checks; `data/NetworkLocationPrefs` wraps `DataStoreUtils` with corruption recovery and metric sanitization for download progress/speed; `MainActivity` hosts `Navigation`, which starts on `Route.Loading` (`ui/NetworkLocationLoadingScreen`) via `rememberLoadingNavBackStack` until `platform/NetworkLocationViewModel.hasLoaded` flips true after checking `OfflineDatabases.allPresent` off-main, then resolves in place to `Route.Status` (`ui/StatusScreen`, `ui/LiveLocationSection`) or `Route.Setup` (`ui/SetupScreen`, `ui/OfflineDatabaseSection`).
**Entry points:** `Route` (`Loading` / `Setup` / `Status`) → `MainActivity.kt` → `Navigation.kt` → `platform/NetworkLocationViewModel.kt`; `intents/ProviderIntentContract.kt` → `service/NetworkLocationService.kt` / `service/GeocodeService.kt` → `provider/LocationProviderImpl.kt` → `provider/OfflineBeaconStore.kt` → `NetworkLocationNative.kt` (Rust solver).

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the database-setup/status UI renders in a spatial panel; everywhere else it renders directly, unchanged. The bound provider services run as before and are not wrapped.

**Gotchas:**
- System-provider registration is signature/role-gated — sideloaded builds won't serve fixes
- Beacon privacy is the product — never log or upload identifiers/positions

## Key files
### Root — entries + native bridges
- com/vayunmathur/networklocation/MainActivity.kt — offline-DB setup & live-status UI host
- com/vayunmathur/networklocation/Navigation.kt — `rememberLoadingNavBackStack` startup gate
- com/vayunmathur/networklocation/Route.kt — `Loading` / `Setup` / `Status`
- com/vayunmathur/networklocation/NetworkLocationNative.kt
- com/vayunmathur/networklocation/GeocoderNative.kt
- com/vayunmathur/networklocation/WpsStoreNative.kt
### data/ + intents/ — preferences owner & IPC contract
- com/vayunmathur/networklocation/data/NetworkLocationPrefs.kt — sole DataStore owner for download progress/speed with corruption recovery and finite/range sanitization
- com/vayunmathur/networklocation/intents/ProviderIntentContract.kt — bind-action, WGS-84 coordinate, and bounded geocode-query validation for exported services
### ui/ — setup, loading, and live status screens
- com/vayunmathur/networklocation/ui/NetworkLocationLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (home top bar, scaffold refresh indicator, polite TalkBack announcement, empty content area)
- com/vayunmathur/networklocation/ui/SetupScreen.kt — first-run offline-DB download screen inside `DesktopMaxWidthContainer`
- com/vayunmathur/networklocation/ui/StatusScreen.kt — adaptive single-column (`DesktopMaxWidthContainer`) on compact/portrait windows and two-pane live-check + databases layout on expanded/landscape-medium windows
- com/vayunmathur/networklocation/ui/OfflineDatabaseSection.kt — off-main DB presence checks and stale pruning/enqueue, `NetworkLocationPrefs` progress observation, TalkBack headings/live regions, >=48dp touch target
- com/vayunmathur/networklocation/ui/LiveLocationSection.kt — lifecycle-aware GPS/network fix feeds and 1s age ticker (`repeatOnLifecycle(STARTED)`), TalkBack headings, merged fix cards, and polite geocode live region
### service/ + provider/ — framework providers
- com/vayunmathur/networklocation/service/NetworkLocationService.kt
- com/vayunmathur/networklocation/service/GeocodeService.kt
- com/vayunmathur/networklocation/provider/LocationProviderImpl.kt — system entry
- com/vayunmathur/networklocation/provider/OfflineBeaconStore.kt
- com/vayunmathur/networklocation/provider/DatabaseStatusProvider.kt
- com/vayunmathur/networklocation/provider/DatabaseStatusContract.kt
- com/vayunmathur/networklocation/provider/LocationReportingTask.kt
### domain/ + platform/ + telephony/ — beacon pipeline & stores
- com/vayunmathur/networklocation/domain/BeaconKeys.kt
- com/vayunmathur/networklocation/domain/PositioningData.kt
- com/vayunmathur/networklocation/platform/LocationFeeds.kt
- com/vayunmathur/networklocation/platform/NearbyWifi.kt
- com/vayunmathur/networklocation/platform/NetworkLocationViewModel.kt — off-main initial database presence check (`hasLoaded`, `allDatabasesPresent`, `refresh`)
- com/vayunmathur/networklocation/platform/OfflineDatabases.kt
- com/vayunmathur/networklocation/telephony/NearbyCells.kt

## Verify (this module only)
```
./gradlew :networklocation:compileDevKotlin
./gradlew :networklocation:lint
./gradlew :networklocation:lintVitalRelease
./gradlew :networklocation:detekt
./gradlew :networklocation:ktlintCheck
./gradlew :networklocation:testDevUnitTest
./gradlew :networklocation:checkMetadata
```
