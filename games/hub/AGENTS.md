# AGENTS.md — games/hub/ (':games:hub')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `games/hub/` + allowed shared modules. Do not root-scan.

_Install: ./install games/hub (dev by default)._
- Gradle: :games:hub / dir: games/hub/
- Package roots present: ui, data, domain, network, provider, intents, platform
- Entry files: MainActivity.kt (no Route.kt — dashboard/list/detail/profile flow)
- Deps: :library, :library:format, :library:ui, :library:room, :library:avatar, :sdk:games, :sdk:controller, :library:e2ee-p2p
- Play on TV: the `:sdk:controller` pad screen lives here (`ui/screens/ControllerPad.kt`, `ui/screens/ControllerPadPane.kt`, `ui/screens/KartControllerDeck.kt`, `ui/screens/KartSteeringSlider.kt`, `ui/screens/PlayOnTvScreen.kt`), backed by `network/PlayOnTvSession.kt` and `data/HubPrefs.kt`. When connected to Kart TV (`gameId == "kart"`), `ControllerPad` renders the inputs-only `KartControllerDeck` (zero 3D rendering on the phone: analog steering slider + optional accelerometer tilt-steering, Gas + Auto-Gas, Drift, Brake, Item, Back-Throw, Rear-View, Pause, P1–P4 slot badge, latency, and haptic rumble) and forwards the active Yuu name and avatar config in the join payload.
- Read-only Yuu provider: `provider/GamesHubProvider.kt` and `provider/GamesHubQueryHandlers.kt` expose `yuu/active` and `yuu` queries over `:sdk:games` so MA games (such as `:games:kart`) can read the active Yuu profile fail-softly without mutating hub data.
- Metadata: metadata_data/games-hub.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Achievements sink for all MA games — profile, XP levels, daily streaks, activity feed, per-game detail, Yuu Studio & Yuu Plaza 3D avatars, and Play-on-TV phone controller. Games report in over local `:sdk:games` IPC; nothing leaves the device.
**Key features:** Dashboard + games list/detail, achievements + XP/level progression, streaks (`StreakCalculator`), local-IPC ingestion via `provider/GamesHubProvider` validated by `intents/GamesHubIpcContract`, OpenAssistant aggregates-only summary intent (`games_get_achievements_summary`: level/XP/streak/counts + ≤5 recent unlocks, no per-game dumps), Play-on-TV phone controller (`PlayOnTvSession.create` async off-main init + `HubPrefs` corruption-recovering DataStore), and wide-screen/tablet adaptive layouts (`isExpandedWidth()`, `isCompactHeight()`, `DesktopMaxWidthContainer`, `adaptiveGridCells()`).
**Architecture:** `ui/screens/` + `ui/components/` (shared `library/ui/game/` chrome, async icon loading via `RememberGameIcons`) → `viewmodel/GameHubViewModel` → `data/GamesHubRepository` over Room (achievements, activity, sessions, streaks, profiles, Yuus) + `data/HubPrefs` for Play-on-TV controller DataStore; `domain/KnownGames` owns the first-party catalog; `util/` holds pure calculators + icon resolution. `GameHubViewModel` derives aggregate flows (`totalPlaytimeFromGamesFlow`, `totalSessionsFlow`, `totalPlaytimeSessionsFlow`, `unlockedAchievementsFlow`, `totalXpFlow`, and `crossGameStatsFlow`/`statsFlow`) in memory from the primary flows (`gamesFlow`, `sessionsFlow`, `allAchievementsFlow`), runs the `KnownGames` PackageManager installed check in parallel with Room profile seeding in `init`, and gates `hasLoaded` only on the five primary Dashboard Room flows (`games`, `allAchievements`, `profile`, `sessions`, `recentActivity`). `HubNavigation` starts on `MainRoute.Loading` (`rememberLoadingNavBackStack` + `LoadingPage()` + `TabbedPagerScaffold(..., loadingRoute = MainRoute.Loading)` keeping the bottom nav bar visible on `ui/screens/HubLoadingScreen.kt`) until `GameHubViewModel.hasLoaded` flips true (even when empty), then resolves to `MainRoute.Dashboard`.
**Entry points:** `MainActivity.kt` → `ui/screens/HubLoadingScreen.kt` → `ui/screens/DashboardScreen.kt` → `viewmodel/GameHubViewModel.kt` → `data/GamesHubRepository.kt`.
**Gotchas:**
- `util/` + `viewmodel/` are NOT closed package roots — don't add more files there
- Games report via `:sdk:games` contract — hub schema changes must stay compatible with every game's reporter
- `data/HubPrefs.kt` is the sole owner of `hub_controller.preferences_pb` (excluded from backup in `data_extraction_rules.xml` and `AppBackupAgent`)

## Key files
### Root — entry (no Route.kt)
- com/vayunmathur/games/hub/MainActivity.kt
### data/ + domain/ + provider/ — Room, prefs, catalog, and IPC sink
- com/vayunmathur/games/hub/data/GamesHubDatabase.kt
- com/vayunmathur/games/hub/data/GamesHubRepository.kt
- com/vayunmathur/games/hub/data/GameStore.kt
- com/vayunmathur/games/hub/data/AchievementStore.kt
- com/vayunmathur/games/hub/data/HubStores.kt
- com/vayunmathur/games/hub/data/HubPrefs.kt — sole DataStore owner (`hub_controller`) with `ReplaceFileCorruptionHandler`
- com/vayunmathur/games/hub/data/dao/AchievementDao.kt
- com/vayunmathur/games/hub/data/dao/ActivityDao.kt
- com/vayunmathur/games/hub/data/dao/GameDao.kt
- com/vayunmathur/games/hub/data/dao/ProfileDao.kt
- com/vayunmathur/games/hub/data/dao/SessionDao.kt
- com/vayunmathur/games/hub/data/dao/StreakDao.kt
- com/vayunmathur/games/hub/data/dao/YuuDao.kt
- com/vayunmathur/games/hub/data/entities/AchievementDefEntity.kt
- com/vayunmathur/games/hub/data/entities/AchievementProgressEntity.kt
- com/vayunmathur/games/hub/data/entities/ActivityEventEntity.kt
- com/vayunmathur/games/hub/data/entities/DailyStreakEntity.kt
- com/vayunmathur/games/hub/data/entities/HubGameEntity.kt
- com/vayunmathur/games/hub/data/entities/PlayerProfileEntity.kt
- com/vayunmathur/games/hub/data/entities/PlaySessionEntity.kt
- com/vayunmathur/games/hub/data/entities/YuuEntity.kt
- com/vayunmathur/games/hub/data/entities/YuuFaceConfig.kt
- com/vayunmathur/games/hub/data/entities/YuuJson.kt
- com/vayunmathur/games/hub/data/YuuPresets.kt — curated starter Yuu presets and deterministic randomizer
- com/vayunmathur/games/hub/data/YuuShareCode.kt — offline `YUU1:` Base64/JSON share-code encoder/decoder
- com/vayunmathur/games/hub/domain/KnownGames.kt
- com/vayunmathur/games/hub/provider/GamesHubProvider.kt — `:sdk:games` sink (synchronous Binder boundary)
- com/vayunmathur/games/hub/provider/GamesHubConverters.kt
- com/vayunmathur/games/hub/provider/GamesHubInsertHandlers.kt
- com/vayunmathur/games/hub/provider/GamesHubQueryHandlers.kt
- com/vayunmathur/games/hub/provider/GamesHubUpdateHandlers.kt
### intents/ — assistant summary & provider validation contracts
- com/vayunmathur/games/hub/intents/AchievementsSummaryIntent.kt — `games_get_achievements_summary` (`library.intents.games.AchievementSummaryData`)
- com/vayunmathur/games/hub/intents/GamesHubIpcContract.kt — caller namespace + field validation contract for `GamesHubProvider`
### network/ — Play-on-TV LAN controller session
- com/vayunmathur/games/hub/network/PlayOnTvSession.kt — async `create(context)` session owning discovery, `ControllerClient`, rumble, and scoped device-key persistence
### viewmodel/ + util/ — state + pure calculators
- com/vayunmathur/games/hub/viewmodel/GameHubViewModel.kt
- com/vayunmathur/games/hub/util/HubUiContract.kt
- com/vayunmathur/games/hub/util/StreakCalculator.kt
- com/vayunmathur/games/hub/util/XpLevelCalculator.kt
- com/vayunmathur/games/hub/util/GameIconResolver.kt
- com/vayunmathur/games/hub/util/FormatUtils.kt
### platform/ — backup agent & launcher
- com/vayunmathur/games/hub/platform/AppBackupAgent.kt — key/value platform backup: `SqlCipherDbCodec` export/re-encrypt of `games-hub-db` (achievements/XP/streaks/profile survive restore; raw DB + `secure_prefs` + `hub_controller` pairings never ship) + `datastore_default`; DB passphrase config is `hubDbConfigs` in `data/GamesHubDatabase.kt`
- com/vayunmathur/games/hub/platform/GameLauncher.kt — guarded game launch / store-listing fallback
### ui/ — dashboard, lists, profile, Yuu plaza, Play-on-TV pad
- com/vayunmathur/games/hub/ui/screens/HubLoadingScreen.kt — stateless startup loading screen for `MainRoute.Loading`
- com/vayunmathur/games/hub/ui/screens/DashboardScreen.kt
- com/vayunmathur/games/hub/ui/screens/DashboardPage.kt
- com/vayunmathur/games/hub/ui/screens/GamesListScreen.kt
- com/vayunmathur/games/hub/ui/screens/GamesListPage.kt
- com/vayunmathur/games/hub/ui/screens/GameDetailScreen.kt
- com/vayunmathur/games/hub/ui/screens/AchievementsScreen.kt
- com/vayunmathur/games/hub/ui/screens/ActivityFeedScreen.kt
- com/vayunmathur/games/hub/ui/screens/ProfileScreen.kt
- com/vayunmathur/games/hub/ui/screens/ProfilePage.kt
- com/vayunmathur/games/hub/ui/screens/PlayOnTvScreen.kt
- com/vayunmathur/games/hub/ui/screens/ControllerPad.kt — phone-as-controller discovery, pairing, and seating panes (routes Kart TV to `KartControllerDeck`)
- com/vayunmathur/games/hub/ui/screens/ControllerPadPane.kt — generic seated gamepad deck (portrait + wide/landscape)
- com/vayunmathur/games/hub/ui/screens/KartControllerDeck.kt — inputs-only ergonomic Kart TV controller deck (steering, tilt toggle, gas/auto-gas, drift, brake, item, back-throw, rear-view, pause, P1–P4 badge, latency, rumble)
- com/vayunmathur/games/hub/ui/screens/KartSteeringSlider.kt — analog horizontal steering wheel slider, pure `tiltToSteer` math, and `DeckHoldButton`
- com/vayunmathur/games/hub/ui/screens/YuuScreen.kt
- com/vayunmathur/games/hub/ui/screens/YuuPage.kt
- com/vayunmathur/games/hub/ui/screens/YuuEditorScreen.kt
- com/vayunmathur/games/hub/ui/screens/YuuEditorPage.kt
- com/vayunmathur/games/hub/ui/screens/YuuDeleteDialog.kt — confirmation dialog route for deleting a Yuu
- com/vayunmathur/games/hub/ui/screens/YuuExportCodeDialog.kt — offline share-code export dialog route
- com/vayunmathur/games/hub/ui/screens/YuuImportCodeDialog.kt — offline share-code import dialog route
- com/vayunmathur/games/hub/ui/screens/RememberGameIcons.kt
- com/vayunmathur/games/hub/ui/screens/RememberGameOpener.kt
- com/vayunmathur/games/hub/ui/screens/RememberInstalledGameIds.kt
- com/vayunmathur/games/hub/ui/yuu/YuuDraft.kt
- com/vayunmathur/games/hub/ui/yuu/YuuEditorContract.kt
- com/vayunmathur/games/hub/ui/yuu/YuuSurfaceIds.kt
- com/vayunmathur/games/hub/ui/yuu/YuuUiContract.kt
- com/vayunmathur/games/hub/ui/components/GameCard.kt
- com/vayunmathur/games/hub/ui/components/DiscoverGameCard.kt
- com/vayunmathur/games/hub/ui/components/AchievementRow.kt
- com/vayunmathur/games/hub/ui/components/ActivityItem.kt
- com/vayunmathur/games/hub/ui/components/XpProgressBar.kt
- com/vayunmathur/games/hub/ui/components/StreakIndicator.kt
- com/vayunmathur/games/hub/ui/components/LevelBadge.kt
- com/vayunmathur/games/hub/ui/components/StatCard.kt
- com/vayunmathur/games/hub/ui/components/AvatarBadge.kt
- com/vayunmathur/games/hub/ui/components/AvatarIcon.kt
- com/vayunmathur/games/hub/ui/components/YuuCategoryPanel.kt
- com/vayunmathur/games/hub/ui/components/YuuColorSwatches.kt
- com/vayunmathur/games/hub/ui/components/YuuPlaceholder.kt
- com/vayunmathur/games/hub/ui/components/YuuPortrait.kt
- com/vayunmathur/games/hub/ui/components/YuuPortraitAccessories.kt
- com/vayunmathur/games/hub/ui/components/YuuPortraitFace.kt
- com/vayunmathur/games/hub/ui/components/YuuPortraitHairAndOutfit.kt
- com/vayunmathur/games/hub/ui/components/YuuPoseGallery.kt
- com/vayunmathur/games/hub/ui/components/YuuStudioPreviewCard.kt
- com/vayunmathur/games/hub/ui/components/YuuTweakSlider.kt
- com/vayunmathur/games/hub/ui/components/YuuVariantGrid.kt

## Verify (this module only)
```
./gradlew :games:hub:compileDevKotlin
./gradlew :games:hub:lint
./gradlew :games:hub:lintVitalRelease
./gradlew :games:hub:testDevUnitTest
./gradlew :games:hub:detekt
```
