# AGENTS.md — games/kart/ (':games:kart')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/kart/` + allowed shared modules. Do not root-scan.

_Install: ./install games/kart (release by default)._
- Gradle: :games:kart / dir: games/kart/
- Package roots present: data, domain, platform, ui
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :sdk:controller, :library:e2ee-p2p
- Metadata: metadata_data/games-kart.md (present)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** 3D kart racer with 12 distinct 3D circuits across 3 cups (Mushroom, Flower, Star) and 3 speed classes (50cc, 100cc, 150cc) — native Rust engine (Vulkan, with a GLES 3.0 fallback for devices without Vulkan), multi-tier drift mini-turbos (Blue → Orange), track boost pads, 5 classic items (Mushroom, wall-bouncing Green Shell, homing Red Shell, Banana hazard, Invincibility Star), elevation-aware chase cam, themed 3D trackside props & start/finish gantry, competitive AI, and a live HUD with position badge, speedometer, drift/boost gauge, race timer, held-item badge, wrong-way warning, and 2D circuit minimap. Played solo against AI drivers or over LAN: this device hosts the race and broadcasts it openly on Wi-Fi, and other phones join as extra drivers from Games Hub with no pairing code.
**Game shape:** `Route` (`Lobby` / `Race` / `Results`) → `platform/KartViewModel` (with `SavedStateHandle` results and local-seat survival) → `domain/` race, minimap geometry, input, and LAN sanitization rules + `platform/KartHost` (`:sdk:controller` lobby fan-in) → `platform/KartNative` → `src/main/rust/` engine; achievements via :library's `AchievementsManager` → `:sdk:games` → hub. Local input (touch + gamepad) is recorded by the ViewModel itself and merged over the host fan-in, so solo races drive even when the LAN host is down.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/KartGameScreen.kt` → `platform/KartViewModel.kt` → `platform/KartNative.kt` / `domain/PlaceholderRace.kt`.
**Layout & accessibility:** `ui/KartGameScreen.kt`, `ui/KartLobbyBody.kt`, `ui/KartRaceHud.kt`, and `ui/KartResultsBody.kt` adapt across phones, landscape phones, foldables, tablets, and TVs using `isExpandedWidth()`, `isMediumWidth()`, `isCompactHeight()`, `DesktopMaxWidthContainer`, `paneContentMargin()`, TV overscan padding (`UI_MODE_TYPE_TELEVISION`), and D-pad initial focus (`FocusRequester` + `focusGroup()`). `ui/KartTouchControls.kt` caps touch-control span on wide displays, enforces >=48dp targets, and exposes `Role.Button`, descriptions, and held/released state for TalkBack; countdown, lap, wrong-way, and finish headers expose headings and live regions.
**Gotchas:**
- Native Rust: crate `kart_engine` in `src/main/rust/` (engine/physics/track/track_catalog/track_catalog_star/mesh/mesh_props/items/race + `vulkan/` and `gles/` renderers, GLSL `kart.vert`/`kart.frag` with per-track `skyColor` compiled to SPIR-V and `kart_gles.*` compiled at runtime by the GLES path). Phone-only: arm64 like every other app; the GLES renderer is the non-Vulkan fallback.
- `platform/KartNative` is the sole `kart_engine` wrapper: every call is gated on `KartNative.isAvailable`; without the `.so` the game runs `domain/PlaceholderRace` — never call native entry points unguarded. `KartNative.configureRace(trackId, speedClassId)` sets the active circuit (`0..11`) and speed class (`0..2`) before `KartNative.startRace`.
- Controller dep IS present (`:sdk:controller`): `platform/KartHost` broadcasts the open LAN game on `_gamepad._tcp` (a `LanGameBeacon` in the TXT record: host name, game, seated/capacity counts, track, open flag), accepts phones with accept-rate shedding and non-blocking preloaded device-key caching on `Dispatchers.IO`, and fans `ControllerInput` into the race loop (`domain/GameInputLoop`); `platform/GamepadDirect` handles a locally attached gamepad in `MainActivity`. PQC identity loads on `Dispatchers.IO` and stays behind lambdas in `KartHost` — this module never touches the `:library:e2ee-p2p` native library directly. `domain/LanSanitizer` validates remote seat ids, display names, track names, and sealed-secret bounds. LAN joins are open: the inner host runs `openJoin = true`, so any phone that reads the broadcast joins from Games Hub with no pairing code and no approval; the beacon turns closed while racing or full. Solo-vs-bots needs no host at all.
- Listing images are hand-captured — Layoutlib can't render the Vulkan surface; `src/screenshotTest` previews cover only the non-surface UI (including `TranslatePreviews` for HUD/item/warning states).
- `KartDataStore` (`data/`) is the sole prefs owner for `settings` (cup, selected track, speed class, and lifetime counters) and `KartPairingStore` (`platform/`) owns `kart_identity` (excluded from both cloud backup and device transfer in `AppBackupAgent` and `res/xml/data_extraction_rules.xml`); both recover from corruption via `ReplaceFileCorruptionHandler` and `IOException` fallbacks. Countdown is in-screen state of `Route.Race`, not a destination.

## Key files
### Root — entry + navigation
- com/vayunmathur/games/kart/MainActivity.kt
- com/vayunmathur/games/kart/Route.kt
- com/vayunmathur/games/kart/Navigation.kt
### data/ — progress store + models
- com/vayunmathur/games/kart/data/KartDataStore.kt
- com/vayunmathur/games/kart/data/KartModels.kt — 3 cups, 12 circuits (`TRACKS`), `SpeedClass`, `KartItem`, `KartProgress`
### domain/ — pure race, minimap, input, and LAN sanitization rules
- com/vayunmathur/games/kart/domain/KartRules.kt
- com/vayunmathur/games/kart/domain/KartMinimapMath.kt — normalized 2D Catmull-Rom / oval minimap outlines and progress interpolation
- com/vayunmathur/games/kart/domain/KartTimeFormat.kt — pure lap and race-clock formatting helpers
- com/vayunmathur/games/kart/domain/LanSanitizer.kt — untrusted LAN display-name, seat-id, sender-id, track-name, and payload bounds
- com/vayunmathur/games/kart/domain/LapTracker.kt
- com/vayunmathur/games/kart/domain/GameInputLoop.kt
- com/vayunmathur/games/kart/domain/PlaceholderRace.kt
- com/vayunmathur/games/kart/domain/RumbleDecider.kt
- com/vayunmathur/games/kart/domain/TouchDriveState.kt — held touch state → `KartControl` / `ControllerInput` encoding
### platform/ — ViewModel, native wrapper, controller host
- com/vayunmathur/games/kart/platform/KartViewModel.kt
- com/vayunmathur/games/kart/platform/NativeStandingsParser.kt — native standings & HUD telemetry JSON parser + builders
- com/vayunmathur/games/kart/platform/KartNative.kt — sole guarded `kart_engine` wrapper
- com/vayunmathur/games/kart/platform/KartHost.kt — `:sdk:controller` lobby host
- com/vayunmathur/games/kart/platform/KartPairingStore.kt
- com/vayunmathur/games/kart/platform/GamepadDirect.kt
- com/vayunmathur/games/kart/platform/RacePhase.kt — `RacePhase` + `KartHudTelemetry`
- com/vayunmathur/games/kart/platform/KartUiContract.kt
- com/vayunmathur/games/kart/platform/KartAchievementsManager.kt
- com/vayunmathur/games/kart/platform/AppBackupAgent.kt
### ui/ — modular race screens, HUD, minimap, touch controls, and native surface
- com/vayunmathur/games/kart/ui/KartGameScreen.kt
- com/vayunmathur/games/kart/ui/KartLobbyBody.kt
- com/vayunmathur/games/kart/ui/KartSetupSelectors.kt
- com/vayunmathur/games/kart/ui/KartCountdownBody.kt
- com/vayunmathur/games/kart/ui/KartRaceHud.kt
- com/vayunmathur/games/kart/ui/KartMinimap.kt
- com/vayunmathur/games/kart/ui/KartResultsBody.kt
- com/vayunmathur/games/kart/ui/KartTouchControls.kt
- com/vayunmathur/games/kart/ui/KartGamePage.kt
- com/vayunmathur/games/kart/ui/KartSurfaceView.kt
### src/main/rust/ — native engine (kart_engine)
- src/main/rust/src/lib.rs — JNI entry points
- src/main/rust/src/engine.rs
- src/main/rust/src/physics.rs
- src/main/rust/src/track.rs
- src/main/rust/src/track_catalog.rs — Sunset Oval + Mushroom/Flower Cup spline circuits
- src/main/rust/src/track_catalog_star.rs — Star Cup spline circuits
- src/main/rust/src/race.rs
- src/main/rust/src/items.rs
- src/main/rust/src/mesh.rs
- src/main/rust/src/mesh_props.rs — start/finish gantry arch + themed trackside 3D props
- src/main/rust/src/renderer.rs
- src/main/rust/src/vulkan/mod.rs
- src/main/rust/src/gles/mod.rs

## Verify (this module only)
```
./gradlew :games:kart:compileDevKotlin :games:kart:lint :games:kart:lintVitalRelease :games:kart:testDevUnitTest :games:kart:detekt
```
