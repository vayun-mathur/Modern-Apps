# AGENTS.md — games/kart/ (':games:kart')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/kart/` + allowed shared modules. Do not root-scan.

_Install: ./install games/kart (release by default)._
- Gradle: :games:kart / dir: games/kart/
- Package roots present: data, domain, platform, ui
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :sdk:controller, :sdk:games, :library:e2ee-p2p
- Metadata: metadata_data/games-kart.md (present)
- Rust: yes / screenshotTest: yes / TV form factor: `src/tv/AndroidManifest.xml` + `src/tv/res/drawable-{xhdpi,xxhdpi}/tv_banner.png` (`-PformFactor=tv` only)

## Overview
**Purpose:** 3D kart racer with 16 original MK8D-paced (~1:50–2:15 at 150cc) tracks across 4 cups (Mushroom, Flower, Star, Crown) — mixing 6 zero-overlap sequential 3-part Point-to-Point courses with distinct per-section biomes, 6 Lap-Evolving circuits with dynamic Lap 2/3 shortcut gates & Lap-3 Overdrive, and real 3D branching Split Paths across all 16 tracks — plus 2 Battle Arenas (Neon Courtyard, Sky Stadium), 5 speed classes (50cc, 100cc, 150cc, Mirror 150cc, 200cc with brake-drifting), and 4 game modes (Grand Prix 4-race championships with `[15,12,10,9,8,7,6,5]` points, Gold/Silver/Bronze trophies & 1–3 Star ratings; VS Race with configurable AI difficulty, item rules, and race count; Time Trials solo 3-lap runs with 3 starting Turbo Cells via Triple Turbo, 3D Ghost recording/playback, and persisted personal bests; and Balloon Battle & Token Rush Battle Modes). Powered by the native Rust `kart_engine` (Vulkan with GLES 3.0 fallback) featuring an 8-racer grid, 1–4 player real split-screen rendering (1P full-screen, 2P top/bottom split, 3P–4P 2×2 grid with live standings + minimap in 3P bottom-right) in both Vulkan and GLES, custom 3D Yuu avatars behind the wheel ("My Yuu" driver via `:sdk:games` read-only provider + per-seat custom Yuu visuals for P1–P4 on TV), 3-tier drift mini-turbos (Blue → Orange → Purple Ultra) with real MK8D steer-in/counter-steer authority contrast and elastic chase camera (outside drift yaw lag + boost forward pullback & FOV punch), Rocket Start timing, Jump Trick Ramps & Glider Pads, banked Mag-Track anti-gravity sections with Spin Boost collisions, track Kado Tokens (0–10 speed bonus, drop on hit), Slipstream drafting, Auto-Accelerate & Smart Steering assists, Rear-View Look-Back camera, a Driver & Kart Builder (4×4 grid of 16 drivers: 15 original Scraplanders-universe species with distinct procedural 3D models plus "My Yuu" across Light/Medium/Heavy, 4 chassis, 4 tire sets, 3 gliders with 5 live physics stat bars reflected in 3D geometry and physics), Double Item Slots with 18 original Kado-universe distance-weighted items (`Turbo Cell`, `Triple Turbo`, `Overdrive Core`, `Bumper Disc`, `Triple Discs`, `Seeker Drone`, `Triple Seekers`, `Sky Striker`, `Slime Pod`, `Triple Slime`, `Spark Mine`, `Shock Ring`, `EMP Pulse`, `Rocket Pod`, `Solar Prism`, `Kado Token`, `Soot Cloud`, including `Shock Ring` countering `Sky Striker`, trailing rear shields, and backward throws), zero-asset procedural PCM audio SFX via `AudioTrack` (`platform/KartAudio.kt`) with persisted mute toggle, and unified mixed-input 1–4P TV multiplayer combining physical Bluetooth/USB/TV gamepads (`domain/GamepadMapper.kt` + `platform/GamepadDirect.kt`) with phones via Games Hub (`:sdk:controller`, inputs-only on phone). HUD lap readouts always use `"Lap"` wording (`R.string.race_lap`) on both looping circuits and sequential 3-part Point-to-Point courses.
**Game shape:** `Route` (`Lobby` / `Race` / `Results`) → `platform/KartViewModel` (delegating to `KartRaceSession`, `KartSeriesScoring`, `KartLobbySettings`, `KartIdentityLoader`, and `KartAudio`, with `SavedStateHandle` results and local-seat survival) → `domain/` race, scoring, minimap geometry, input, and LAN sanitization rules + `platform/KartHost` (`:sdk:controller` lobby fan-in) → `platform/KartNative` → `src/main/rust/` engine; achievements via :library's `AchievementsManager` → `:sdk:games` → hub. Local input (touch + gamepad) is recorded by the ViewModel itself and merged over the host fan-in, so solo races drive even when the LAN host is down.
**Entry points:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/KartGameScreen.kt` → `platform/KartViewModel.kt` → `platform/KartNative.kt` / `domain/PlaceholderRace.kt`.
**Layout & accessibility:** `ui/KartGameScreen.kt`, `ui/KartLobbyBody.kt`, `ui/KartBuilderPanel.kt`, `ui/KartRaceHud.kt`, and `ui/KartResultsBody.kt` adapt across phones, landscape phones, foldables, tablets, and TVs using `isExpandedWidth()`, `isMediumWidth()`, `isCompactHeight()`, `DesktopMaxWidthContainer`, `paneContentMargin()`, TV overscan padding (`UI_MODE_TYPE_TELEVISION`), and D-pad initial focus (`FocusRequester` + `focusGroup()`). `ui/KartTouchControls.kt` caps touch-control span on wide displays, enforces >=48dp targets, exposes Left/Right/Rear-View + Gas/Brake/Drift/Item/Back-Throw controls, and sets `Role.Button`, descriptions, and held/released state for TalkBack; countdown, lap, wrong-way, and finish headers expose headings and live regions.
**Gotchas:**
- Native Rust: crate `kart_engine` in `src/main/rust/` (modularized with every `.rs` file ≤500 lines enforced by `:games:kart:rustFileLength`, stylized PBR/clearcoat/emissive/fog/shadow/particle GLSL `kart.vert`/`kart.frag` compiled to SPIR-V and `kart_gles.*` compiled at runtime by the GLES path, shared 512×512 procedural PBR texture atlas in `pbr_atlas.rs`, pure-Rust glTF 2.0 `.glb` loader in `glb_loader.rs`/`glb_decode.rs`/`glb_render.rs` fed by `platform/KartAssets.kt` from bundled mobile-LOD Theme #3 assets in `src/main/assets/models/` with `noCompress += ".glb"`, physics-driven articulated driver animations in `driver_anim.rs`, `TRACK_VERT_CAP = 196_608`, `DYNAMIC_VERT_CAP = 65_536`). Phone-only: arm64 like every other app; the GLES renderer is the non-Vulkan fallback.
- `platform/KartNative` is the sole `kart_engine` wrapper: every call is gated on `KartNative.isAvailable`; without the `.so` the game runs `domain/PlaceholderRace` — never call native entry points unguarded. `KartNative.configureRaceEx(...)` configures track (`0..15` circuits, `16..17` arenas), speed class (`0..4`), game mode (`0..4`), AI difficulty, item rules, assists, and driver/chassis/tires/glider build before `KartNative.startRace`; `KartNative.loadGhost` / `getGhostData` handle Time Trials ghost persistence; `KartNative.setExtraInput` and `triggerRocketStart` feed rear-view, trick, backward-throw, trailing-hold, and Rocket Start cues.
- Controller dep IS present (`:sdk:controller`): `platform/KartHost` broadcasts the open LAN game on `_gamepad._tcp` (`LanGameBeacon`), accepts phones with accept-rate shedding and non-blocking preloaded device-key caching on `Dispatchers.IO`, and fans `ControllerInput` into the race loop (`domain/GameInputLoop`); `platform/GamepadDirect` handles a locally attached gamepad in `MainActivity`. PQC identity loads on `Dispatchers.IO` and stays behind lambdas in `KartHost`. LAN joins are open (`openJoin = true`); the beacon turns closed while racing or full.
- Listing images are hand-captured — Layoutlib can't render the Vulkan surface; `src/screenshotTest` previews (`MetadataPreviews.kt`, `TranslatePreviews.kt`, `TranslateItemPreviews.kt`) cover all non-surface UI and every translatable string for red-box translation context.
- `KartDataStore` (`data/`) is the sole prefs owner for `settings` (cup, track, arena, speed class, mode, AI difficulty, item rule, VS race count, kart build, assists, audio mute, per-`(cup, speedClass)` trophy/star records, per-track Time Trials personal bests + ghost data, and lifetime counters) and `KartPairingStore` (`platform/`) owns `kart_identity` (excluded from backup and device transfer); both recover from corruption via `ReplaceFileCorruptionHandler` and `IOException` fallbacks. Countdown is in-screen state of `Route.Race`, not a destination.

## Key files
### Root — entry + navigation
- com/vayunmathur/games/kart/MainActivity.kt
- com/vayunmathur/games/kart/Route.kt
- com/vayunmathur/games/kart/Navigation.kt
### data/ — progress store + catalogs + models
- com/vayunmathur/games/kart/data/KartDataStore.kt — preferences, cup trophies/stars, Time Trials bests & ghosts
- com/vayunmathur/games/kart/data/KartModels.kt — `SpeedClass` (5), `GameMode` (5), `AiDifficulty`, `ItemRule`, `KartItem` (18), `CupTrophy`, `KartProgress`
- com/vayunmathur/games/kart/data/KartTrackCatalog.kt, KartTrackCatalogEarly.kt, KartTrackCatalogLate.kt — 4 Cups, 16 tracks (`TRACKS`, with `isPointToPoint` & `splitBranches`), 2 Battle Arenas (`ARENAS`)
- com/vayunmathur/games/kart/data/KartGarageCatalog.kt, KartDriverRoster.kt — 16-driver Scraplanders roster (15 original species + My Yuu), 4 chassis, 4 tires, 3 gliders, `KartBuild`, 5 normalized stat bars
### domain/ — pure race, scoring, minimap, input, and LAN sanitization rules
- com/vayunmathur/games/kart/domain/KartRules.kt — Grand Prix `[15,12,10,9,8,7,6,5]` points, trophy/star awards, Rocket Start timing
- com/vayunmathur/games/kart/domain/KartMinimapMath.kt — normalized & mirrored 2D minimap geometry for closed circuits, open Point-to-Point splines, split branches, and battle arenas
- com/vayunmathur/games/kart/domain/KartTimeFormat.kt — pure lap and race-clock formatting helpers
- com/vayunmathur/games/kart/domain/LanSanitizer.kt — untrusted LAN display-name, seat-id, sender-id, track-name, and payload bounds
- com/vayunmathur/games/kart/domain/LapTracker.kt
- com/vayunmathur/games/kart/domain/GameInputLoop.kt
- com/vayunmathur/games/kart/domain/GamepadMapper.kt — pure Android gamepad key/axis mapping, dynamic P1–P4 slot assignment, and unified phone + controller TV lobby slot model
- com/vayunmathur/games/kart/domain/PlaceholderRace.kt — software fallback simulation for all modes/items when native `.so` is absent
- com/vayunmathur/games/kart/domain/RumbleDecider.kt
- com/vayunmathur/games/kart/domain/TouchDriveState.kt — held touch state (steer/gas/brake/drift/item/back-throw/rear-view) → `ControllerInput`
### platform/ — ViewModel, audio, native wrapper, controller host
- com/vayunmathur/games/kart/platform/KartViewModel.kt — garage setup, series orchestration, countdown, and persistence
- com/vayunmathur/games/kart/platform/KartRaceSession.kt — native & placeholder race/battle tick loops, SFX dispatch, and rumble
- com/vayunmathur/games/kart/platform/KartSeriesScoring.kt — Grand Prix / VS Race / Time Trials / Battle finish scoring
- com/vayunmathur/games/kart/platform/KartLobbySettings.kt — lobby selector & assist mutations
- com/vayunmathur/games/kart/platform/KartIdentityLoader.kt — PQC identity, achievements JSON, grid snapshot, active track resolver
- com/vayunmathur/games/kart/platform/KartAudio.kt — zero-asset procedural 16-bit PCM SFX synthesizer (`AudioTrack`)
- com/vayunmathur/games/kart/platform/NativeStandingsParser.kt — native telemetry JSON parser + `KartSavedResults` SavedStateHandle codec
- com/vayunmathur/games/kart/platform/KartNative.kt — sole guarded `kart_engine` JNI wrapper (includes `.glb` asset registration)
- com/vayunmathur/games/kart/platform/KartAssets.kt — scans `assets/models/*.glb` and hands bundled glTF 2.0 models to `KartNative.registerGlbAsset` with seamless procedural fallback
- com/vayunmathur/games/kart/platform/KartHost.kt — `:sdk:controller` lobby host
- com/vayunmathur/games/kart/platform/KartPairingStore.kt
- com/vayunmathur/games/kart/platform/GamepadDirect.kt
- com/vayunmathur/games/kart/platform/RacePhase.kt — `RacePhase` + `KartHudTelemetry`
- com/vayunmathur/games/kart/platform/KartUiContract.kt
- com/vayunmathur/games/kart/platform/KartAchievementsManager.kt
- com/vayunmathur/games/kart/platform/AppBackupAgent.kt
### ui/ — modular race screens, garage builder, HUD, minimap, touch controls, and native surface
- com/vayunmathur/games/kart/ui/KartGameScreen.kt
- com/vayunmathur/games/kart/ui/KartLobbyBody.kt
- com/vayunmathur/games/kart/ui/KartTvLobbySlots.kt — D-pad-navigable 4-slot (`P1`–`P4`) TV lobby row showing phones, hardware controllers, and Yuu badges
- com/vayunmathur/games/kart/ui/KartSplitScreenOverlay.kt — 2P/3P/4P split-screen quadrant HUD overlay + 3P bottom-right live standings/minimap card
- com/vayunmathur/games/kart/ui/KartPauseOverlay.kt — controller/D-pad-navigable in-race pause overlay (Resume / Quit)
- com/vayunmathur/games/kart/ui/KartSetupSelectors.kt
- com/vayunmathur/games/kart/ui/KartVsOptionsPanel.kt
- com/vayunmathur/games/kart/ui/KartBuilderPanel.kt
- com/vayunmathur/games/kart/ui/KartDriverGrid.kt — 4×4 D-pad-navigable 16-driver Scraplanders select grid with species avatar badges and live lore profile card
- com/vayunmathur/games/kart/ui/KartCountdownBody.kt
- com/vayunmathur/games/kart/ui/KartRaceHud.kt
- com/vayunmathur/games/kart/ui/KartItemRoulette.kt — MK8D-style paired circular Double Item Roller with continuous vertical scrolling, motion blur, deceleration, elastic lock-in bounce, and white-gold burst flash
- com/vayunmathur/games/kart/ui/KartItemArtwork.kt — glossy shaded 3D-style Canvas artwork helpers for all 18 `KartItem`s
- com/vayunmathur/games/kart/ui/KartHudSpeedGauge.kt
- com/vayunmathur/games/kart/ui/KartItemLabels.kt
- com/vayunmathur/games/kart/ui/KartMinimap.kt
- com/vayunmathur/games/kart/ui/KartResultsBody.kt
- com/vayunmathur/games/kart/ui/KartTouchControls.kt
- com/vayunmathur/games/kart/ui/KartGamePage.kt
- com/vayunmathur/games/kart/ui/KartSurfaceView.kt
### src/main/rust/ — native engine (kart_engine, all files <= 500 lines)
- src/main/rust/src/lib.rs — JNI entry points (including `nativeRegisterGlbAsset`)
- src/main/rust/src/engine.rs, engine_io.rs — frame assembly (opaque PBR + alpha shadows/particles split), telemetry JSON, dynamic chase-camera projection, renderer integration
- src/main/rust/src/glb_loader.rs, glb_decode.rs, glb_render.rs — pure-Rust glTF 2.0 `.glb` parser (multi-node hierarchy, smooth normals, UV0, COLOR_0, u8/u16/u32 indices, PBR factors, embedded PNG/JPEG texture buffer views), global runtime asset registry, and hierarchical animated vehicle/driver sub-mesh emitter (`src/main/assets/models/{kado,kart_classic,std_item_box,std_coin,std_boost_pad}.glb`)
- src/main/rust/src/driver_anim.rs — physics-driven articulated `DriverAnimPose` (steering & 3-tier drift lean/vibration, jump-trick fist-pumps, boost kickback, rear-view look-back twist, forward/backward item throw, hit recoil & spin-out, podium victory cheer vs 4th–8th defeat slump, tail/scarf sway) applied to both `.glb` hierarchies and all 16 procedural drivers
- src/main/rust/src/pbr_atlas.rs, skybox.rs, particles.rs — 512×512 procedural PBR texture atlas (8 tiles: asphalt, kerbs, scrolling boost chevrons, underwater stone/caustics, brushed steel grating, neon glass grid, rocky terrain noise, soft radial sprite), per-biome Skybox Dome + grounded soft radial contact shadows, and pooled 512-particle GPU billboard VFX system
- src/main/rust/src/race_config.rs, build_parts.rs, driver_roster.rs — game modes, AI difficulty, item rules, 16-driver Scraplanders roster + chassis/tires/gliders & physics stats
- src/main/rust/src/camera.rs — studied MK8D elastic chase camera (smooth `~8°–14°` outside drift yaw lag revealing 3/4 side-rear slide + elastic boost forward-pullback `+1.4 m` & `60°→72°` FOV punch, Anti-Grav roll, ramp pitch, hit micro-shake)
- src/main/rust/src/physics.rs, physics_pack.rs, physics_transform.rs — 5 speed classes, 3-tier drift with `hop_z` (`~0.12 s`) pre-drift hop, locked drift direction (`drift_lock_dir`) with MK8D steer-in vs counter-steer turn authority contrast, separate inward `drift_slip_angle`, damped nose-up `boost_pitch` wheelie, Rocket Start, Kado Tokens, ramps/gliders, Underwater buoyancy + rear propeller, steep 45°–90° Anti-Gravity wheel-fold + Spin-Boosts, Bounce-Pads, Speed-Bump chain tricks, elevated Rail-Grinds, wheel spin, suspension pitch/roll, slipstream, assists
- src/main/rust/src/track.rs, track_math.rs, track_sections.rs, track_splits.rs, track_zones.rs, track_catalog.rs, track_catalog_early.rs, track_catalog_flower.rs, track_catalog_star.rs, track_catalog_crown.rs, track_catalog_arenas.rs — 16 MK8D-paced tracks (6 zero-overlap 3-part Point-to-Point courses with distinct per-section biomes, 6 Lap-Evolving circuits, branching `SplitBranch` road forks, plus Underwater, 90° Anti-Grav, Bounce-Pad, Speed-Bump, Rail-Grind, and final-stretch `HiddenPlacementZone` zones) + 2 Battle Arenas + Mirror flip
- src/main/rust/src/items.rs, items_sim.rs, items_ai.rs — 18 original Kado-universe items (`TurboCell`, `TripleTurbo`, `OverdriveCore`, `BumperDisc`, `TripleDiscs`, `SeekerDrone`, `TripleSeekers`, `SkyStriker`, `SlimePod`, `TripleSlime`, `SparkMine`, `ShockRing`, `EmpPulse`, `RocketPod`, `SolarPrism`, `KadoToken`, `SootCloud`), MK8D placement + distance-behind-1st item distribution (`deal_item_for_distance`, `deal_double_item_pair` with no-double-Token rule and 25s EMP gate), projectiles, split-branch & Point-to-Point AI, and Battle AI
- src/main/rust/src/race.rs, race_setup.rs, race_items.rs, race_render.rs — 8-racer loop, Double Item Slots, trailing shields, Shock Ring counter, Time Trials, Battle Mode, compact GPU particle spawning, elastic chase-camera integration, Look-Back camera
- src/main/rust/src/ghost.rs — 10 Hz Time Trials ghost recorder, 60 Hz interpolator, compact text codec
- src/main/rust/src/mesh.rs, mesh_kart.rs, mesh_kart_parts.rs, mesh_driver_prims.rs, mesh_scrap_drivers.rs, mesh_scrap_drivers_b.rs, mesh_scrap_drivers_c.rs, mesh_yuu_driver.rs, mesh_yuu_param.rs, mesh_yuu_styles.rs, mesh_yuu_accessories.rs, yuu_traits.rs, mesh_items.rs, mesh_splits.rs, mesh_track_features.rs, mesh_zones.rs, mesh_props.rs — stylized PBR 3D meshes (`KartVertex` 60B: pos/normal/color/uv/mat) for karts/parts/gliders/propellers/hover-wheels, 15 distinct Scraplanders species & continuous parametric sculpted 3D Yuu cockpit drivers, items, coins, split-path decks & lap-evolving holographic gates/overdrive pads, Point-to-Point lap-gate arches & finish gantries, ramps, Mag-Track/Anti-Grav rails, Underwater portals, Bounce-Pads, Speed-Bumps, Rail-Grinds, arenas, and per-biome trackside props
- src/main/rust/src/split_screen.rs, renderer.rs, vulkan/{mod.rs,buffers.rs,pipeline.rs,renderer.rs,texture.rs,swapchain.rs,context.rs}, gles/{mod.rs,buffers.rs,shaders.rs,renderer.rs,egl.rs} — 1–4P split-screen viewport layout and multi-viewport Vulkan & GLES 3.0 stylized PBR + clearcoat + alpha-blended shadow/particle renderers (via `library/gpu` / `gpu_support`) with shared 512×512 PBR atlas sampling

## Verify (this module only)
```
./gradlew :games:kart:rustFileLength :games:kart:metadata :games:kart:testDevUnitTest :games:kart:compileDevAndroidTestKotlin :games:kart:lint :games:kart:lintVitalRelease :games:kart:detekt :games:kart:ktlintCheck -PformFactor=phone
```
