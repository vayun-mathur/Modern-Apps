# AGENTS.md — home/ (':home', ':home:protocol')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `home/` + `home/protocol/` + allowed shared modules. Do not root-scan.

_Install: ./install home (release by default). One pure-client APK for phones and TVs._
- TV banner: `android:banner="@drawable/banner"` on the application and on `MainActivity` (Modern-Apps banner family PNGs in `drawable-xhdpi`/`drawable-xxhdpi`).
- Gradle: :home / dir: home/ ; :home:protocol / dir: home/protocol/
- Companion hardware hub firmware: `firmware/matter-hub/` (Zephyr on NXP RW612 / u-blox IRIS-W106-10B)
- Package roots present: ui, data, domain, platform, network, intents, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :home:protocol, :library:tv, :library:xr
- Metadata: metadata_data/home.md (present)
- Rust: no / screenshotTest: yes (`MetadataPreviews.kt`)

## Overview
**Purpose:** Pure client APK for the dedicated Wi-Fi-only hardware Matter hub (`firmware/matter-hub/`). Both phones and TVs run as LAN clients of the hardware hub; there is no TV-as-hub role, no cloud, and no account (open LAN join on `_ma-home._tcp`).
**Key features:**
- NSD discovery on `_ma-home._tcp` (`HomeContract`, protocol v2; TXT `fn`/`pv`/`id`/`ht`), versioned JSON over `int32be(len)`-framed TCP
- First-boot BLE GATT Wi-Fi provisioning (`HubBleContract`, `Route.HubSetup`) on phones to connect an unconfigured Wi-Fi-only hardware hub (`MA-Hub-*`) to home Wi-Fi
- Full Matter device control on phone and TV (`OnOff`, `LevelControl`, `ColorControl`, `DoorLock`, plus `TemperatureMeasurement`, `RelativeHumidity`, and `OccupancySensing` readouts)
- Matter commissioning from phone (`Route.Commission`) via QR payload (`MT:...`) or 11/21-digit manual code (`HomeMessage.CommissionByPayload`), device rename, multi-admin sharing window (`OpenCommissioningWindow`), and removal (`RemoveDevice`)
- Shared `HomeViewModel` driving touch phone UI (`PhoneNavigation`) and D-pad TV UI (`TvNavigation`, `TvHubPickerScreen`, `TvHubScreen`, `TvDeviceScreen`)
- Phone-local arrive/leave automations (`Route.Automations` / `Route.AutomationEditor`): each phone independently watches its own Wi-Fi (`platform/WifiHomeDetector`, one TRANSPORT_WIFI NetworkCallback, no polling), matches designated home networks from `HomePrefs` (SSID when readable, BSSID when the SSID is redacted; neither readable means no guess), and runs enabled rules through `platform/AutomationRunner` (Matter command via a remembered-hub session, Todo task via `intents/TodoTaskClient`, or a local notification). Leave is debounced 2 min and each rule has a cooldown in the pure `domain/AutomationEvaluator`; detection runs without the UI from `HomeApplication` + `service/AutomationBootReceiver`, phones only via `FormFactor`, and only while automations are enabled.
**Architecture / data-flow:** `MainActivity` (`FormFactor.isTv` selects only UI layout; `onStart`/`onStop` toggle NSD discovery via `HomeViewModel.setDiscoveryActive`) → `Navigation` → `PhoneNavigation` / `TvNavigation` → `platform/HomeViewModel` (with `BleSetupActions` for BLE onboarding) → `network/Networking` (NSD discovery, framed TCP `HubConnection`, internal `HubBleProvisioner`) → dedicated hardware Matter hub. Startup holds `Route.Loading` (`ui/HomeLoadingScreen.kt` on phone with `AppScaffold(isRefreshing = true, refreshEnabled = false)` keeping top-bar chrome over a clean empty body; `ui/TvHomeLoadingScreen.kt` on TV with `TvGrid` header + `TvLoading()`) via `rememberLoadingNavBackStack` until `HomeViewModel.hasLoaded` flips true after initial `HomePrefs.lastHub` DataStore load completes (even when empty), then crossfades (`LoadingPage()`) to `Route.Hubs` or `Route.TvHubs`. On medium/expanded screens `PhoneNavigation` pairs `Route.Hub` (`ListPage` with `ui/DeviceDetailPlaceholder.kt`) and `Route.Device` (`ListDetailPage`) side by side, `HubScreen` renders devices in an adaptive multi-column grid, and form/list screens constrain content via `DesktopMaxWidthContainer`. A dropped TCP session auto-reconnects via `domain/ReconnectPolicy` backoff (1 s doubling to 30 s cap) while keeping the last snapshot visible; the hub's `HelloAck` + `Snapshot` resyncs state. Wire contracts live in `:home:protocol` and are mirrored in `firmware/matter-hub/src/`.
**Entry points + reading order:** `Route.kt` → `MainActivity.kt` → `Navigation.kt` → `platform/HomeViewModel.kt` → `network/Networking.kt` → wire: `home/protocol/HomeContract.kt`, `HubBleContract.kt`, `HomeMessages.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the phone `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the phone controller UI renders in a spatial panel; everywhere else it renders directly, unchanged. The TV path runs outside the wrap.
**Gotchas:**
- Sessions stay alive via `HubConnection` pings every `HomeContract.PING_INTERVAL_MS` answered with `Pong` (readers time out at `READ_TIMEOUT_MS`)
- Local Network Protection (API 37+): `ACCESS_LOCAL_NETWORK` is a runtime permission (`domain/LocalNetworkAccess`); `Networking.localNetworkBlocked` separates refused discovery from an empty network
- BLE Wi-Fi provisioning requires `BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT` on API 31+ (`domain/BleProvisionAccess`) and uses `HubBleContract` UUIDs mirrored in `firmware/matter-hub/src/hub_ble_contract.h`
- Level `0..254` is Matter scale everywhere on the wire; phone sliders commit one command on drag end (`LevelScale.fromSlider` / `ColorTempScale.clampMireds`) and hub `StateChanged` frames resync only while not dragging
- All blocking socket I/O runs on `Networking`'s injected IO dispatcher (`network/NetworkingThreadingTest`)
- `android:allowBackup="false"` and exclude-all `data_extraction_rules.xml`: local hub addresses, home Wi-Fi SSIDs/BSSIDs, and automation rules are never exported to cloud backup or device transfer
- `HomeApplication` owns the single process-lifetime `appScope` shared with `service/AutomationBootReceiver` via `AutomationHost`

## Key files
### Root — entry + navigation
- com/vayunmathur/home/MainActivity.kt
- com/vayunmathur/home/HomeApplication.kt — minimal Application owning phone automation startup (+ AutomationHost)
- com/vayunmathur/home/Navigation.kt
- com/vayunmathur/home/Route.kt
### intents/ + service/ — automation glue
- com/vayunmathur/home/intents/TodoTaskClient.kt — background client for Todo's InsertTodoIntent servant
- com/vayunmathur/home/service/AutomationBootReceiver.kt — BOOT_COMPLETED restart of detection
### protocol/ (:home:protocol) — LAN & BLE wire contracts
- com/vayunmathur/home/protocol/HomeContract.kt — protocol v2, `_ma-home._tcp`, TXT keys, cluster/device-type/command ids
- com/vayunmathur/home/protocol/HubBleContract.kt — BLE GATT UUIDs and JSON codec for Wi-Fi-only hub onboarding
- com/vayunmathur/home/protocol/HomeMessages.kt — session, snapshot, command, commissioning, and registry DTOs + framing
### data/ — prefs
- com/vayunmathur/home/data/HomePrefs.kt — sole DataStore prefs owner (remembered hub, home Wi-Fi networks, automation rules + last results as JSON)
### domain/ — pure model + validation
- com/vayunmathur/home/domain/MatterModel.kt — commissioning state, level/color scales, sensor formatters
- com/vayunmathur/home/domain/MatterCommissioning.kt — QR (`MT:...`), manual code, and Wi-Fi credential validation
- com/vayunmathur/home/domain/LocalNetworkAccess.kt — API 37 local-network gate, API 31 BLE gate, NSD `ResolveGate`
- com/vayunmathur/home/domain/ReconnectPolicy.kt — client reconnect backoff schedule
- com/vayunmathur/home/domain/Automations.kt — home-network, rule, and run-result models + SSID/BSSID matching
- com/vayunmathur/home/domain/AutomationEvaluator.kt — pure arrive/leave state machine (2 min leave debounce, per-rule cooldown)
### network/ — single networking entry point
- com/vayunmathur/home/network/Networking.kt — NSD discovery, client TCP socket/framing, BLE setup facade
- com/vayunmathur/home/network/HubBleProvisioner.kt — internal BLE GATT client for hub Wi-Fi provisioning
### platform/ — shared client engine
- com/vayunmathur/home/platform/FormFactor.kt — TV vs phone UI presentation detection
- com/vayunmathur/home/platform/HomeViewModel.kt — discovery, live session, commands, commissioning, BLE hub setup
- com/vayunmathur/home/platform/WifiHomeDetector.kt — TRANSPORT_WIFI callback reduced to pure Wi-Fi observations; current-network capture for setup
- com/vayunmathur/home/platform/AutomationRunner.kt — executes fired rules (hub session, Todo client, notification) and records honest results
### ui/ — phone + TV client surfaces
- com/vayunmathur/home/ui/PhoneNavigation.kt — phone navigation host
- com/vayunmathur/home/ui/HomeLoadingScreen.kt — phone startup `Route.Loading` screen keeping home top bar and setup-hub action over a clean empty body
- com/vayunmathur/home/ui/HubPickerScreen.kt — phone hub list, remembered hub, BLE setup entry
- com/vayunmathur/home/ui/HubSetupScreen.kt — phone BLE scan + Wi-Fi credential provisioning
- com/vayunmathur/home/ui/HubWifiFormSection.kt — Wi-Fi SSID/password and hub-name form for BLE hub onboarding
- com/vayunmathur/home/ui/HubScreen.kt — phone hub health, rooms, adaptive device grid, add-device action
- com/vayunmathur/home/ui/DeviceDetailPlaceholder.kt — two-pane tablet/foldable detail placeholder before a device is selected
- com/vayunmathur/home/ui/DeviceScreen.kt — phone device host combining controls and management sections
- com/vayunmathur/home/ui/DeviceControlsSection.kt — cluster controls (OnOff/Level/Color/Lock) and sensor readouts
- com/vayunmathur/home/ui/DeviceManagementSection.kt — device rename, multi-admin sharing code, and removal controls
- com/vayunmathur/home/ui/CommissionScreen.kt — phone Matter QR/manual commissioning + optional Wi-Fi credentials
- com/vayunmathur/home/ui/AutomationsScreen.kt — phone home-Wi-Fi setup + rules list with last-fired results
- com/vayunmathur/home/ui/AutomationEditorScreen.kt — phone route-based rule editor
- com/vayunmathur/home/ui/HomeDeviceIcon.kt — device-type icon mapping and state summary formatting
- com/vayunmathur/home/ui/TvNavigation.kt — TV client navigation host
- com/vayunmathur/home/ui/TvHomeLoadingScreen.kt — TV startup `Route.Loading` screen keeping the hub-picker header over a clean empty grid with `TvLoading()`
- com/vayunmathur/home/ui/TvHubPickerScreen.kt — TV D-pad hub picker
- com/vayunmathur/home/ui/TvHubScreen.kt — TV D-pad device grid
- com/vayunmathur/home/ui/TvDeviceScreen.kt — TV D-pad device controls
- com/vayunmathur/home/ui/HomeTvTheme.kt — TV theme (`MaTvTheme`)

## Verify (this module only)
```
./gradlew :home:lint :home:lintVitalRelease :home:testDevUnitTest :home:protocol:testDevUnitTest
./gradlew :home:assembleDev
./check home
```
