# AGENTS.md — home/ (':home', ':home:protocol')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `home/` + `home/protocol/` + allowed shared modules. Do not root-scan.

_Install: ./install home (release by default). One APK for TV and phone._
- TV banner: `android:banner="@drawable/banner"` on the application and on `MainActivity` (Modern-Apps banner family PNGs in `drawable-xhdpi`/`drawable-xxhdpi`: shared #17191F background, blue accent chip with the `home` launcher-icon symbol, white "Home" wordmark).
- Gradle: :home / dir: home/ ; :home:protocol / dir: home/protocol/
- Package roots present: ui, data, domain, platform, network, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :home:protocol, :library:room, :library:tv
- Metadata: metadata_data/home.md (present)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** One APK, two roles. On a TV it is the home hub: it advertises on the LAN, keeps the device registry, and serves phones. On a phone it discovers that hub and controls its devices live. No account, no cloud, no pairing code (open LAN join, the Kart model).
**Key features:**
- NSD discovery/advertising on `_ma-home._tcp` (home/protocol contract; TXT name/version/hub id), versioned JSON protocol over framed TCP
- Hub registry in Room (rooms/devices/attributes, Matter-shaped node/endpoint/cluster ids) behind `HomeRepository`; hub state transitions are pure in `domain/HubReducer`
- The hub's first real device is the TV itself (node 1, endpoint 1): LevelControl drives its music-stream volume; on fixed-volume HDMI outputs (fixed line-level, volume on the downstream TV/amp) it attempts HDMI-CEC system-audio step control instead, and OnOff drives mute (stream `ADJUST_MUTE`/`ADJUST_UNMUTE`, or one CEC mute key on fixed outputs; a TV cannot power itself off from an app, so standby is never claimed). Actuation needs `MODIFY_AUDIO_SETTINGS` (manifest); without it `AudioManager` silently ignores volume changes. After every TV command the hub reads the actual level/mute back and persists/broadcasts that (and reseeds it at hub start), so screens show the real level — on fixed-volume outputs the read-back wins over the requested level, because CEC volume cannot be read back
- TV hub UI (`TvHubScreen`/`TvDeviceScreen`, D-pad cards) and phone client UI (hub picker, hub devices, device controls) in the same module
**Architecture / data-flow:** TV: `MainActivity` (FormFactor TV) → `service/HubService` → `platform/HubController` (registry + server + command routing) → `network/Networking` server/NSD → phones. Phone: `ui/` picker/hub/device → `platform/HomeViewModel` → `network/Networking` discovery/client → hub; a dropped session auto-reconnects to the same hub with `domain/ReconnectPolicy` backoff (1 s doubling to a 30 s cap) until the user disconnects, keeping the last snapshot on screen under a reconnecting status, and the hub's hello snapshot resyncs state. Wire DTOs and framing live in `:home:protocol`; `network/Networking` is the only class touching NSD or sockets.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → TV: `platform/HubController.kt` + `platform/TvEndpointController.kt`; phone: `platform/HomeViewModel.kt`; wire: `home/protocol/HomeContract.kt` + `HomeMessages.kt`.
**Matter status (honest):** The hub is a LAN hub plus a real Matter discovery/registry layer; it is not yet a Matter controller for external nodes. Real today: (a) Matter-over-Wi-Fi discovery via NSD in `network/Networking` (`_matterc._udp` commissionable + `_matter._tcp` operational), parsed by the pure `domain/MatterDiscovery` parsers (discriminator `D`, vendor/product `VP`, commissioning mode/device type, operational fabric+node ids from the 32-hex instance name); (b) registry records for Matter nodes (`DeviceBackend.MATTER_NODE`, fabric/vendor/product/device-type, `CommissioningState` DISCOVERED -> COMMISSIONING -> OPERATIONAL/FAILED through the pure `domain/MatterCommissioning` state machine, Room v2) — discovered commissionable nodes are persisted under a provisional id derived from their discriminator, operational nodes under their real fabric node id; (c) commissioning detail/action as `Route.TvCommission` on TV and lifecycle display on phone/TV device screens; (d) `domain/MatterCommissioning.ThreadDataset` carries an external border router's active dataset as validated data (the hub is not a border router and does not join Thread). Blocked: commissioning and command/control of external Matter nodes. `platform/MatterNodeController` sits behind the `domain/MatterController` seam and, until a CHIP transport exists, returns not-applied with the unavailable reason for every command/commission — the hub records no state a device never took. `platform/ChipControllerNative` is the guarded loader for the future vendored `libchip_controller.so`.
**SDK availability (checked 2026-12-06 via the devvm proxy, metadata only):** Google Play Services Matter is `com.google.android.gms:play-services-home:16.0.0` on `google()` (AAR 159,346 bytes, POM deps play-services-base/basement/tasks 18.x) — it exists, but it makes Google the fabric admin (commissioning into the Google Home fabric, not this hub's own fabric), requires GMS (absent on GrapheneOS/onn-style devices), and is neither in `gradle/libs.versions.toml` nor in the offline Gradle cache, so it is not added: adopting it is an owner supply-chain decision, and even then it does not satisfy an own-fabric hub. `com.google.home:*` is 404 on Google Maven. No CHIP/`chip-controller` AAR was found on Maven Central/Google Maven, and project-chip connectedhomeip publishes no pinned, checksum-able Android controller AAR (source builds are multi-GB C++); the exact unblock artifact is an owner-approved vendored build of connectedhomeip's Android controller (`libchip_controller.so` + JNI/Kotlin API) per ABI including armeabi-v7a, placed behind `ChipControllerNative`. `tsmatterserver` does not exist on npm (404); the real TypeScript Matter stack is matter.js (`@matter/main` 0.18.1, Apache-2.0, with `@matter/nodejs`; formerly `@project-chip/matter-node.js`) — a Node.js controller/server with no Android controller path, rejected for the TV hub (it would need a Node/JS runtime embedded on a 32-bit TV box; the same code on an always-on Linux host would make that host the hub, not the TV). `python-matter-server` 8.1.2 (PyPI, Apache-2.0, CHIP-based) is the proven Linux-host controller with the same host-not-TV caveat.
**Gotchas:**
- Role is decided once in `MainActivity.onCreateBeforeContent` (UiMode TV or leanback without touchscreen); the wrong role's stack is never initialised
- `HubController` is process-wide and owned by `HubService`; the TV UI only reads its flows
- Hub ids are created once and persisted by `HomePrefs`; phones remember the last hub the same way
- Level 0..254 is Matter scale everywhere on the wire; conversion to stream volume happens only in `TvEndpointController`/`LevelScale` (integer half-up rounding, so 0→0 and 254→stream max are exact, stream max reports back as exactly 254, and every stream index round-trips). The phone slider commits exactly one `MoveToLevel` per drag, on drag end (`LevelScale.fromSlider`), and hub broadcasts resync the slider only while it is not being dragged
- Fixed-volume HDMI outputs: `TvEndpointController` detects them via `AudioManager.isVolumeFixed()`, a stream set that reads back unapplied, or a stream mute that reads back unapplied (which falls back to one CEC mute key in the same command and marks the output fixed, symmetric with the level path); `domain/TvVolumePolicy` then chooses stream, bounded CEC steps (at most `MAX_CEC_STEPS` volume keys per command via the public `AudioManager.dispatchMediaKeyEvent`, with a guarded reflective `hdmi_control` playback-client probe first — the `android.hardware.hdmi` classes are system-only and absent from the public SDK), or read-back-only. The HDMI classes must not be compiled against or assumed present
- Sessions are kept alive by `HubConnection` itself: it pings every `HomeContract.PING_INTERVAL_MS` and each owner answers `Pong` (hub in `HubController`, phone in `HomeViewModel`), because both readers time out at `READ_TIMEOUT_MS` — an idle session with no pings tears itself down. `HubController`'s scope is recreated on `stop()` so a restarted `HubService` (timeout/sticky restart) serves again instead of launching into a cancelled scope
- Local Network Protection (API 37+): `ACCESS_LOCAL_NETWORK` is a runtime permission there, not install-time — `HubPickerScreen` requests it, `domain/LocalNetworkAccess` is the pure gate, and `Networking.localNetworkBlocked` (a StateFlow) distinguishes a refused browse from an empty network in the picker; below API 37 the permission does not exist and no grant is needed
- The hub advertises under a tagged mDNS instance name (`HomeContract.hubInstanceName`, retries numbered up to `MAX_INSTANCE_ATTEMPTS`) because the registrar can swallow instance-name conflicts without a callback; phones display TXT `fn`, never the instance name. TV "Serving" means the server socket is bound — `Networking.advertiseFailed`/`localNetworkBlocked` say whether phones can actually find it
- Phone resolves are claimed through `domain/ResolveGate` (10 s expiry, released on every resolve outcome) and discovery/advertising restart on a default-network change
- Threading: all blocking socket I/O (server bind, client connect, read loop, framed writes) runs on `Networking`'s injected IO dispatcher (`Dispatchers.IO` in production); `Networking.connect`/`startServer`, `HubConnection.send` and `HubServer.broadcast` are suspending, and cancelling a connect closes its socket. `HomeViewModel` stays on `viewModelScope` (main) only for `StateFlow` state and launches commands so their writes hop to IO; `HubController`'s scope is IO (Room/DataStore, `AudioManager` actuation and broadcasts off the main thread), with TV UI reading its `StateFlow`s. NSD register/browse/resolve are platform binder calls, not socket I/O. Guarded by `network/NetworkingThreadingTest`

## Key files
### Root — entry + navigation
- com/vayunmathur/home/MainActivity.kt
- com/vayunmathur/home/Navigation.kt
- com/vayunmathur/home/Route.kt
### protocol/ (:home:protocol) — LAN wire
- com/vayunmathur/home/protocol/HomeContract.kt — version, service type, TXT keys, cluster/command ids
- com/vayunmathur/home/protocol/HomeMessages.kt — hello/snapshot/state/command DTOs, JSON codec, framing
### data/ — registry + prefs
- com/vayunmathur/home/data/HomeDatabase.kt — rooms/devices/attributes rows, DAOs, converters
- com/vayunmathur/home/data/HomeRepository.kt — RoomRepository owner; whole-home state flow
- com/vayunmathur/home/data/HomePrefs.kt — sole prefs owner (last hub, hub identity)
### domain/ — pure model + rules
- com/vayunmathur/home/domain/MatterModel.kt — hub state types, level scale, value parsing
- com/vayunmathur/home/domain/HubReducer.kt — command/state transitions + MatterController seam
- com/vayunmathur/home/domain/ReconnectPolicy.kt — phone reconnect backoff schedule (pure)
- com/vayunmathur/home/domain/LocalNetworkAccess.kt — API 37 local-network gate + ResolveGate (pure discovery bookkeeping)
- com/vayunmathur/home/domain/TvVolumePolicy.kt — fixed-volume actuation decision + bounded CEC step/mute rules (pure)
- com/vayunmathur/home/domain/MatterDiscovery.kt — Matter mDNS service types + commissionable/operational parsing (pure)
- com/vayunmathur/home/domain/MatterCommissioning.kt — commissioning state machine, setup-request validation, ThreadDataset data (pure)
### network/ — single LAN entry point
- com/vayunmathur/home/network/Networking.kt — NSD advertise/discover, hub server, client connections
### platform/ — role engines
- com/vayunmathur/home/platform/FormFactor.kt — TV vs phone role
- com/vayunmathur/home/platform/HubController.kt — TV hub engine (registry, server, routing)
- com/vayunmathur/home/platform/TvEndpointController.kt — TV volume/mute MatterController
- com/vayunmathur/home/platform/MatterNodeController.kt — external Matter node controller; honestly unavailable without CHIP transport
- com/vayunmathur/home/platform/ChipControllerNative.kt — guarded loader for the future vendored libchip_controller.so
- com/vayunmathur/home/platform/HomeViewModel.kt — phone discovery/session/commands
### service/ — hub lifetime
- com/vayunmathur/home/service/HubService.kt — foreground hub service (TV role)
### ui/ — phone + TV surfaces
- com/vayunmathur/home/ui/HubPickerScreen.kt — phone hub list + no-hub retry
- com/vayunmathur/home/ui/HubScreen.kt — phone devices on the connected hub
- com/vayunmathur/home/ui/DeviceScreen.kt — phone on/off + level controls
- com/vayunmathur/home/ui/TvHubScreen.kt — TV hub status + device grid
- com/vayunmathur/home/ui/TvDeviceScreen.kt — TV-local device controls
- com/vayunmathur/home/ui/TvCommissionScreen.kt — TV commissioning detail/action for one discovered Matter node (Route.TvCommission)
- com/vayunmathur/home/ui/HomeTvTheme.kt — TV theme (shared MaTvTheme)

## Verify (this module only)
```
./gradlew :home:lint :home:lintVitalRelease :home:testDevUnitTest :home:protocol:testDevUnitTest
./gradlew :home:assembleDev
./check home
```
