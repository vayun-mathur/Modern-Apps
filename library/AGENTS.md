# AGENTS.md — library/ (':library')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/` + allowed shared modules. Do not root-scan.

- Gradle: :library / dir: library/
- Package roots present: intents
- Entry files: util/Navigation.kt + util/AssistantIntent.kt (no MainActivity/Route — base library)
- Deps: :sdk:games
- Metadata: metadata_data/library.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Base library every module depends on — navigation keys, cross-app `AssistantIntent` + shared IPC DTOs (`intents/<app>`), `DatabaseItem`/`ReorderableDatabaseItem` interfaces, messenger, backup/storage helpers, game-hub reporting.
**How to use:** Routes implement `util/NavKey`; screens navigate via `util/Navigation.kt` (+ bottom-bar/motion/results helpers). Cross-app calls go through `AssistantIntent<In,Out>` with DTOs in `library.intents.<app>`. Room entities implement `util/DatabaseItem` (Room 3 annotations, `DatabaseMigrations`, `DefaultConverters`, `MatchingDao`, and `RoomRepository` live in `:library:room`); backups via `BackupAgent`/`BackupHelper`/`BackupFormat`. Games report via `GameHubReporter`/`DailyStreakReporter`.
**Entry points:** `util/Navigation.kt` → `util/NavKey` (same file) → `util/AssistantIntent.kt` → `intents/notes/` (copy-pattern) → `util/AppMessages.kt`.
**Themes:** `res/values*/themes.xml` carries `Theme.General.Base` (window + Android 12+ splash background, light/dark + v33 twins, and `windowSoftInputMode="stateUnchanged|adjustNothing"` so `ViewRootImpl` never auto-resolves `adjustUnspecified` to `adjustPan` on pure-Compose windows while Compose animates `WindowInsets.ime`) and `Theme.General.Translucent` (headless biometric host; keeps `windowDisablePreview` + empty splash icon). The splash icon is not here — a library cannot reference an app's icon — so build-logic generates each app's `Theme.General` as Base plus `windowSplashScreenAnimatedIcon=@drawable/ic_splash_logo` (that app's generated transparent foreground logo, tinted `#000000` in light mode and `#FFFFFF` in dark mode).
**Gotchas:** `util/` here is grandfathered (this IS the util library) — the no-`util/` rule applies to apps, not this module. DTO changes break every consumer — keep `intents/` backward-compatible.

## Key files
### intents/ — shared IPC DTOs (one package per app)
- com/vayunmathur/library/intents/appstore/AppStoreData.kt
- com/vayunmathur/library/intents/notes/NoteData.kt
- com/vayunmathur/library/intents/notes/InsertNoteData.kt
- com/vayunmathur/library/intents/calendar/EventData.kt
- com/vayunmathur/library/intents/clock/ClockData.kt
- com/vayunmathur/library/intents/contacts/ContactData.kt
- com/vayunmathur/library/intents/email/EmailData.kt
- com/vayunmathur/library/intents/findfamily/FamilyMemberData.kt
- com/vayunmathur/library/intents/fooddelivery/OrderLookupData.kt
- com/vayunmathur/library/intents/maps/DirectionsData.kt
- com/vayunmathur/library/intents/maps/PlaceData.kt — capped place DTOs (`MapsPlaceSearchQuery`, `SavedPlacesQuery`, `PlaceData`; shared caps `MAX_PLACE_RESULTS=10`, `MAX_PLACE_TEXT_CHARS=120`)
- com/vayunmathur/library/intents/music/MusicData.kt
- com/vayunmathur/library/intents/games/GamesData.kt
- com/vayunmathur/library/intents/taxi/RideEstimateData.kt
- com/vayunmathur/library/intents/weather/WeatherData.kt
- com/vayunmathur/library/intents/health/HealthMetricData.kt — aggregate-only health summary query/result (no record-level fields)
- com/vayunmathur/library/intents/health/LogMealContract.kt — validated cross-app `ACTION_LOG_MEAL` intent contract for logging external meals into `:health` / Health Connect
- com/vayunmathur/library/intents/todo/AddGroceryItemsContract.kt — validated cross-app `ACTION_ADD_GROCERY_ITEMS` intent contract for syncing grocery items into `:todo`'s Grocery view
- com/vayunmathur/library/intents/calculator/CalculatorData.kt
- com/vayunmathur/library/intents/astronomy/AstronomyData.kt — `TonightQuery`/`AstronomyTonightData` (capped summary, `MAX_TONIGHT_SUMMARY_CHARS`)
- com/vayunmathur/library/intents/weather/WeatherForecastData.kt — capped forecast query/result (`WeatherForecastQuery` days ≤5, hours ≤12; summary entries only)
- com/vayunmathur/library/intents/travel/TravelData.kt — `TripsQuery` + summaries-only `TripSummaryData` (name, dates, status, destination count)
- com/vayunmathur/library/intents/translate/TranslateData.kt — `TranslateQuery`/`TranslateResultData` + 1,000-in/2,000-out caps for `translate_text`
- com/vayunmathur/library/intents/photos/PhotoData.kt — metadata-only photo search DTOs (no URI/bytes/thumbnail fields by design)
- com/vayunmathur/library/intents/youpipe/YouPipeData.kt
- com/vayunmathur/library/intents/files/FileData.kt
### util/ — navigation, intents, messenger, storage, games glue
- com/vayunmathur/library/util/Navigation.kt — `NavKey` + `MainNavigation` + `rememberNavBackStack` + `rememberLoadingNavBackStack` / `rememberOverlayLoadingNavBackStack` (startup `Route.Loading` resolution); `MainNavigation` registers the dialog, backdrop, overlay and list-detail scene strategies, provides one `OverlayHostState` per host, and lays out optional `startBar`/`bottomBar` chrome beside the base scene while full-screen `BackdropPage()` overlays paint above both; leaving a `LoadingPage()` entry always crossfades (`NavMotion.Sibling`); it consumes `navigationBars ∪ ime` for its base NavDisplay area and publishes `LocalHostOwnsBottomInsets` whenever its `bottomBar` slot renders a bar (bars such as `BottomNavBar` claim those insets themselves), so the shared `Scaffold` wrapper in `:library:ui` drops the bottom side from its content padding and hosted screens never pad for the same keyboard twice; routes where the bar is hidden keep their own IME handling, and an outer host's ownership (e.g. TabbedPagerScaffold's tab bar) is preserved through a nested `MainNavigation`
- com/vayunmathur/library/util/NavigationBackdrop.kt — `BackdropPage()` full-screen overlay route kind (`BackdropSceneStrategy` + `BackdropScene`, implementing nav3 `OverlayScene`) that keeps the last non-backdrop destination composed live underneath (skipping earlier stacked backdrop entries so only the topmost backdrop mounts at once), handles system Back, blocks pointer passthrough, resets `LocalHostOwnsBottomInsets` / `LocalSharedTransitionScope`, and lets `DialogPage()` entries stack cleanly above it
- com/vayunmathur/library/util/NavigationBottomBar.kt
- com/vayunmathur/library/util/SiblingRoutes.kt — ordered sibling-route groups: adjacent/replace navigation (`navigateToSibling*`) so swipe/tab switches never grow the back stack; index/deep-link resolution for legacy selectors
- com/vayunmathur/library/util/NavigationMotion.kt — `NavMotion` + `DetailPage`/`ZoomPage`/`FullscreenPage`/`SiblingPage`/`MorphPage`/`LoadingPage` metadata helpers
- com/vayunmathur/library/util/NavigationOverlay.kt — `OverlayPage()` route kind for panels on a persistent host: an `OverlaySceneStrategy` (registered in `MainNavigation` beside dialog/list-detail) holds host + overlay entries in one `OverlayScene` keyed by the host, the overlay entry's content is published into `OverlayHostState` and rendered by the host's `OverlayHostSlot` (its sheet/side panel), and with no host slot composed the scene renders the entry as a bottom-anchored panel over the still-composed host; the host is composed exactly once across overlay push/pop
- com/vayunmathur/library/util/NavigationResults.kt
- com/vayunmathur/library/util/AssistantIntent.kt — `AssistantIntent` base activity, `IntentTargetStatus` (`AVAILABLE`/`APP_NOT_INSTALLED`/`ACTIVITY_MISSING`), and `IntentLauncher` (queries `PackageManager.resolveActivity` directly for explicit components and degrades `ActivityNotFoundException` to typed unavailable-target results)
- com/vayunmathur/library/util/AppMessages.kt — `AppMessages.show()` (never `Toast`)
- com/vayunmathur/library/util/Notifications.kt
- com/vayunmathur/library/util/RoomViewModel.kt — pure `DatabaseItem` and `ReorderableDatabaseItem` interfaces (Room 3 helpers live in `:library:room`)
- com/vayunmathur/library/util/DatabaseHelper.kt
- com/vayunmathur/library/util/BackupAgent.kt
- com/vayunmathur/library/util/BackupHelper.kt
- com/vayunmathur/library/util/BackupFormat.kt
- com/vayunmathur/library/util/DataStoreUtils.kt — typed sync/suspend/Flow preferences store; `snapshot()` reads `dataStore.data.first()` once into a `DataStoreSnapshot` and updates the synchronous mirror
- com/vayunmathur/library/util/AppPreferencesEntry.kt
- com/vayunmathur/library/util/GameHubReporter.kt
- com/vayunmathur/library/util/GameHubCompose.kt
- com/vayunmathur/library/util/DailyStreakReporter.kt
- com/vayunmathur/library/util/DailyChallengeStore.kt
- com/vayunmathur/library/util/Achievement.kt
- com/vayunmathur/library/util/AchievementsManager.kt
- com/vayunmathur/library/util/LevelStatsRepository.kt
- com/vayunmathur/library/util/IntentHelper.kt
- com/vayunmathur/library/util/FileDropModifier.kt — `onFileDrop` (see notes/)
- com/vayunmathur/library/util/SecureResultReceiver.kt
- com/vayunmathur/library/util/SharedEditableText.kt
- com/vayunmathur/library/util/Markdown.kt
- com/vayunmathur/library/util/Format.kt
- com/vayunmathur/library/util/LocalizedDateNames.kt
- com/vayunmathur/library/util/Util.kt
### sensor/ — shared sensors
- com/vayunmathur/library/sensor/OrientationManager.kt — fuses rotation-vector (or accel+mag fallback) into `orientation`; `start()` re-fetches sensors on every attempt and `isRunning` is true only when at least one `registerListener` actually succeeds, so a failed registration never latches and a later `start()`/`refresh()` retries; `refresh()` is the idempotent retry entry for lifecycle resume/focus hooks

## Verify (this module only)
```
./gradlew :library:compileDevKotlin
./gradlew :library:lint
```
