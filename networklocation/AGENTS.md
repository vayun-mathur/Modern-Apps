# AGENTS.md — networklocation/ (':networklocation')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `networklocation/` + allowed shared modules. Do not root-scan.

_Install: ./install networklocation (dev by default)._
- Gradle: :networklocation / dir: networklocation/
- Package roots present: domain, platform, provider, service, telephony, ui
- Entry files: MainActivity.kt (database-setup + live-status UI) + provider/LocationProviderImpl.kt (system provider entry)
- Deps: :library:locationprovider, :library:downloadservice, :library:xr
- Metadata: metadata_data/networklocation.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Privileged system network-location + geocoder provider — Wi-Fi/cell fixes without GPS and offline geocoding, solved on-device in Rust. Beacons never leave the phone; internet only for one-time offline-DB downloads.
**Key features:** `provider/LocationProviderImpl` serves system fixes from `provider/OfflineBeaconStore` over `service/NetworkLocationService`; `service/GeocodeService` resolves offline; `MainActivity` manages offline-DB downloads (`ui/SetupScreen`, `ui/OfflineDatabaseSection`) and live GPS/network/geocoder status (`ui/StatusScreen`, `ui/LiveLocationSection`).
**Entry points:** `provider/LocationProviderImpl.kt` → `provider/OfflineBeaconStore.kt` → `service/NetworkLocationService.kt` → `NetworkLocationNative.kt` (Rust solver).

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the database-setup/status UI renders in a spatial panel; everywhere else it renders directly, unchanged. The bound provider services run as before and are not wrapped.

**Gotchas:**
- System-provider registration is signature/role-gated — sideloaded builds won't serve fixes
- Beacon privacy is the product — never log or upload identifiers/positions

## Key files
### Root — entries + native bridges
- com/vayunmathur/networklocation/MainActivity.kt — offline-DB setup & live-status UI host
- com/vayunmathur/networklocation/Navigation.kt
- com/vayunmathur/networklocation/Route.kt
- com/vayunmathur/networklocation/NetworkLocationNative.kt
- com/vayunmathur/networklocation/GeocoderNative.kt
- com/vayunmathur/networklocation/WpsStoreNative.kt
### ui/ — setup and live status screens
- com/vayunmathur/networklocation/ui/SetupScreen.kt
- com/vayunmathur/networklocation/ui/StatusScreen.kt
- com/vayunmathur/networklocation/ui/OfflineDatabaseSection.kt
- com/vayunmathur/networklocation/ui/LiveLocationSection.kt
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
- com/vayunmathur/networklocation/platform/OfflineDatabases.kt
- com/vayunmathur/networklocation/telephony/NearbyCells.kt

## Verify (this module only)
```
./gradlew :networklocation:compileDevKotlin
./gradlew :networklocation:lint
./gradlew :networklocation:checkMetadata
```
