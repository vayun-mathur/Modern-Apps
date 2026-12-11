# AGENTS.md — vpn/ (':vpn')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `vpn/` + allowed shared modules. Do not root-scan.

_Install: ./install vpn (dev by default)._
- Gradle: :vpn / dir: vpn/
- Package roots present: ui, data, domain, intents, platform, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:network, :library:xr
- Metadata: metadata_data/vpn.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Offline-first WireGuard VPN client — user-imported configs, per-app bypass, connection logging. Tunnel crypto runs in a native Rust library.
**Key features:**
- WireGuard configs (`.conf` and `.mavpn` bundle import) with connect/disconnect via `service/VpnTunnelService`
- Per-app bypass list (`data/VpnPrefs` → `platform/BypassList` + `ui/BypassListPage`) with All/Bypassed filtering; SNI parsing + packet inspection + DNS cache in `service/`
- Connection log persisted in Room; Material You UI
**Architecture / data-flow:** `intents/VpnIntentContract` validates every exported `MainActivity` launch/view/preferences intent and `VpnTunnelService` command (rejecting app-private `file://` URIs and capping import/payload sizes); `ui/` config list/detail + geo picker + logging → `platform/VpnViewModel` → `data/VpnRepository` over SQLCipher Room (`VpnConfig`, connection-log entities) and `data/VpnPrefs` over DataStore with corruption recovery; tunnel control goes ViewModel → `service/VpnTunnelService` → Rust core via `util/VpnNative` JNI bridge; `service/ConnectionTracker` feeds the log.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `intents/VpnIntentContract.kt` → `Navigation.kt` (`rememberLoadingNavBackStack` with `LoadingPage()` rendering `ui/VpnLoadingScreen.kt` inside `TabbedPagerScaffold(..., loadingRoute = Route.Loading)` until `VpnViewModel.hasLoaded` emits, then `Route.Tunnels`; App Info `ACTION_APPLICATION_PREFERENCES` opens directly to `Route.Settings`) → `ui/ConfigListPage.kt` → `platform/VpnViewModel.kt` → `service/VpnTunnelService.kt` → `util/VpnNative.kt`.
**Adaptive layouts & security:**
- On medium/expanded windows, `Route.Tunnels` (`ListPage`) displays `ui/VpnDetailPlaceholder.kt` until a tunnel or geo destination (`ListDetailPage`) is opened beside it, highlights the active selection, and replaces open detail panes cleanly. `BypassListPage`, `LoggingContent`, `GeoPickerPage`, `GeoCountryPage`, `GeoCityPage`, `ConfigDetailPage`, and `SettingsPage` cap content width with `DesktopMaxWidthContainer` / `DesktopContentMaxWidth` while keeping top bars full-bleed.
- `android:allowBackup="false"` and deny-all `res/xml/data_extraction_rules.xml` keep WireGuard private keys, PSKs, `.mavpn` bundles, connection logs, and bypass preferences off cloud backup and device transfer. `VpnConfig`, `VpnConfigEntity`, and `WgQuickImport` redact private keys and PSKs in `toString()`; UI saved state holds only numeric config ids and boolean visibility toggles, never exported key text.
- `NetworkClient` initializes with `TrustBundle.FIRST_PARTY` (`:library:network` is used only for `OfflineAware`; WireGuard runs over raw UDP).

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost` inside `OfflineAware`: on headsets with spatial UI the VPN UI renders in a spatial panel; everywhere else it renders directly, unchanged.

**Gotchas:**
- `util/` is NOT a closed package root — don't add more files there
- Tunnel state lives in the service + Rust core — UI reflects, never drives; reconnect races come from driving twice
- VPN permission + always-on/blocking modes are system-mediated; test grant/revoke, not just in-app toggles
- WireGuard import (`WgConfigParser`, also used for `.mavpn` servers) is single-peer: configs with multiple `[Peer]` sections are rejected rather than merged into one tunnel
- An `Endpoint` (or `.mavpn` manifest endpoint override) with a numeric port outside 1-65535 is rejected at import; already-stored configs with an invalid or unresolvable endpoint fail cleanly at tunnel start before `buildTun()` establishes a TUN interface, surface an error via `AppMessages`, and stop the service cleanly instead of throwing out of the tunnel coroutine

## Key files
### Root — entry + navigation
- com/vayunmathur/vpn/MainActivity.kt
- com/vayunmathur/vpn/Navigation.kt
- com/vayunmathur/vpn/Route.kt
### intents/ — validated IPC contracts
- com/vayunmathur/vpn/intents/VpnIntentContract.kt — launch/import URI and tunnel-service command validation
### data/ — configs, prefs, connection log (Room + DataStore)
- com/vayunmathur/vpn/data/VpnDatabase.kt
- com/vayunmathur/vpn/data/VpnRepository.kt
- com/vayunmathur/vpn/data/VpnPrefs.kt — single DataStore preferences owner with corruption recovery
- com/vayunmathur/vpn/data/VpnConfig.kt
- com/vayunmathur/vpn/data/MavpnImport.kt
- com/vayunmathur/vpn/data/ConnectionLogDao.kt
- com/vayunmathur/vpn/data/ConnectionLogEntity.kt
### domain/ — pure geo & bundle parsing
- com/vayunmathur/vpn/domain/GeoPickerData.kt
- com/vayunmathur/vpn/domain/MavpnBundle.kt
### platform/ — ViewModel + bypass
- com/vayunmathur/vpn/platform/VpnViewModel.kt
- com/vayunmathur/vpn/platform/BypassList.kt
### service/ — tunnel, inspection, tracking
- com/vayunmathur/vpn/service/VpnTunnelService.kt
- com/vayunmathur/vpn/service/TunnelRouteRules.kt
- com/vayunmathur/vpn/service/TunnelPacketLogger.kt
- com/vayunmathur/vpn/service/ConnectionTracker.kt
- com/vayunmathur/vpn/service/PacketInspector.kt
- com/vayunmathur/vpn/service/SniParser.kt
- com/vayunmathur/vpn/service/DnsCache.kt
- com/vayunmathur/vpn/service/AppResolver.kt
### util/ — Rust bridge
- com/vayunmathur/vpn/util/VpnNative.kt — JNI bridge into the WireGuard core
### ui/ + ui/components/ — configs, bypass, logging
- com/vayunmathur/vpn/ui/VpnTabs.kt
- com/vayunmathur/vpn/ui/VpnLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (Tunnels top app bar, wired import FAB, scaffold refresh indicator, clean empty body inside `TabbedPagerScaffold`)
- com/vayunmathur/vpn/ui/VpnDetailPlaceholder.kt — two-pane detail placeholder shown on medium/expanded windows before a tunnel is selected
- com/vayunmathur/vpn/ui/ConfigListPage.kt
- com/vayunmathur/vpn/ui/ConfigListContent.kt
- com/vayunmathur/vpn/ui/ConfigDetailPage.kt
- com/vayunmathur/vpn/ui/BypassListPage.kt
- com/vayunmathur/vpn/ui/LoggingPage.kt — Top apps sibling route + `LOGGING_SIBLINGS` order
- com/vayunmathur/vpn/ui/LoggingMostVisitedPage.kt, LoggingTopDomainsPage.kt, LoggingRedirectPage.kt — Most visited / Top domains sibling routes; legacy `Route.Logging(tab)` deep-link redirect
- com/vayunmathur/vpn/ui/LoggingContent.kt — shared leaderboard rows; per-kind contents in TopAppsLeaderboard.kt / MostVisitedLeaderboard.kt / TopDomainsLeaderboard.kt
- com/vayunmathur/vpn/ui/SettingsPage.kt
- com/vayunmathur/vpn/ui/GeoPickerPage.kt
- com/vayunmathur/vpn/ui/GeoCountryPage.kt
- com/vayunmathur/vpn/ui/GeoCityPage.kt
- com/vayunmathur/vpn/ui/dialogs/DeleteAllLogsDialog.kt
- com/vayunmathur/vpn/ui/components/BypassHelpers.kt
- com/vayunmathur/vpn/ui/components/GeoActivation.kt
- com/vayunmathur/vpn/ui/components/GeoServerRow.kt

## Verify (this module only)
```
./gradlew :vpn:compileDevKotlin
./gradlew :vpn:lint
./gradlew :vpn:checkMetadata
```
