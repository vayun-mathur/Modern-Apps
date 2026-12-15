# AGENTS.md — share/ (':share')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `share/` + allowed shared modules. Do not root-scan.

_Install: ./install share (dev by default)._
- Gradle: :share / dir: share/
- Package roots present: ui, data, domain, platform, network, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt + SharePopupActivity.kt (share-sheet entry)
- Deps: :library:xr (raw TCP/BLE transports and the Rust protocol core are otherwise self-contained)
- Metadata: metadata_data/share.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** Offline Quick Share-compatible nearby file transfer — real protocol interop with stock Android, E2EE via UKEY2, device-to-device with no server.
**Key features:**
- Send from the system share sheet (`SharePopupActivity` → `ShareIntentContract` → `SharePopupSheet`); discovery over BLE + NSD mDNS
- Encrypted TCP transport (`TcpTransport`, Rust `ShareNative` protocol core); receive with the app closed (Quick Settings tile + boot-gated controller backed by `SharePrefs`)
- Received files stay app-private in `ReceivedFileStore` (scoped to `files/received/` in `file_paths.xml`) until the user saves/shares them
**Architecture / data-flow:** Launcher send: `Navigation.kt` starts on `Route.Loading` (`ShareLoadingScreen`) via `rememberLoadingNavBackStack` until `ShareViewModel.hasLoaded` flips true as soon as local outgoing-URI state hydrates and `startScan()` begins, then resolves in place to `Route.Share` (`ShareSendPage`, with `AppScaffold(isRefreshing = true)` and scanning card while discovery runs). Share-sheet send: share intent → `ShareIntentContract` validation → popup (`SharePopupActivity`) → `ShareViewModel` (with `SavedStateHandle` persistence for outgoing URIs) → discovery managers → `ShareTransferService` → `TcpTransport`. Receive: tile/boot → `SharePrefs` → `ShareReceiveController` → `PostGate` → notifier → `ShareSaveActivity`. `domain/protocol/ShareSession` models the handshake; `protocol/ShareNative` is the Rust JNI bridge.
**Entry points + reading order:** `SharePopupActivity.kt` (send) / `platform/receive/ShareReceiveController.kt` (receive) → `Route` (`Loading` / `Share`) → `Navigation.kt` → `platform/ShareViewModel.kt` → `domain/protocol/ShareSession.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the launcher root (`AppPermissionsGate` + `Navigation`) in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the share UI renders in a spatial panel; everywhere else it renders directly, unchanged. The exported share targets (`SharePopupActivity`, `ShareSaveActivity`) are not wrapped and render exactly as before.

**Gotchas:**
- `protocol/` is NOT a closed package root — don't add more files there
- Protocol interop with stock Android is version-sensitive — changes need cross-device testing, not just unit tests
- Receive path must work with the app closed; never assume an Activity context there

## Key files
### Root — UI entry
- com/vayunmathur/share/MainActivity.kt
- com/vayunmathur/share/Navigation.kt
- com/vayunmathur/share/Route.kt
### data/ — preferences owner
- com/vayunmathur/share/data/SharePrefs.kt
### intents/ — exported share-intent contract
- com/vayunmathur/share/intents/ShareIntentContract.kt
### domain/protocol/ — session model
- com/vayunmathur/share/domain/protocol/ShareSession.kt
### network/transport/ — encrypted TCP
- com/vayunmathur/share/network/transport/TcpTransport.kt
### platform/ — ViewModel, permissions, receive pipeline
- com/vayunmathur/share/platform/ShareViewModel.kt
- com/vayunmathur/share/platform/ShareUiContract.kt
- com/vayunmathur/share/platform/SharePermissions.kt
- com/vayunmathur/share/platform/ReceivedFileStore.kt
- com/vayunmathur/share/platform/discovery/BleDiscoveryManager.kt
- com/vayunmathur/share/platform/discovery/NsdDiscoveryManager.kt
- com/vayunmathur/share/platform/discovery/NearbyDevice.kt
- com/vayunmathur/share/platform/receive/ShareReceiveController.kt
- com/vayunmathur/share/platform/receive/PostGate.kt
- com/vayunmathur/share/platform/receive/ShareReceiveNotifier.kt
- com/vayunmathur/share/platform/receive/ShareNotificationReceiver.kt
- com/vayunmathur/share/platform/receive/ShareSaveActivity.kt
- com/vayunmathur/share/platform/receive/ShareBootReceiver.kt
- com/vayunmathur/share/platform/receive/ShareReceiveTileService.kt
- com/vayunmathur/share/platform/transfer/ShareTransferService.kt
### protocol/ — Rust bridge
- com/vayunmathur/share/protocol/ShareNative.kt
### ui/ — popup sheet + send screen
- com/vayunmathur/share/ui/ShareLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (Share top bar, scaffold refresh indicator, empty content area)
- com/vayunmathur/share/ui/SharePopupActivity.kt — share-sheet entry
- com/vayunmathur/share/ui/SharePopupSheet.kt
- com/vayunmathur/share/ui/SharePopupContent.kt
- com/vayunmathur/share/ui/SharePopupBody.kt
- com/vayunmathur/share/ui/ShareSendPage.kt
- com/vayunmathur/share/ui/ShareSendScreen.kt
- com/vayunmathur/share/ui/ShareSendContent.kt
- com/vayunmathur/share/ui/DeviceRow.kt
- com/vayunmathur/share/ui/OutgoingFilesCard.kt
- com/vayunmathur/share/ui/TransferCard.kt

## Verify (this module only)
```
./gradlew :share:compileDevKotlin
./gradlew :share:lint
./gradlew :share:checkMetadata
```
