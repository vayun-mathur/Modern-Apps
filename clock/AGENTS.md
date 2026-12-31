# AGENTS.md — clock/ (':clock')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `clock/` + allowed shared modules. Do not root-scan.

_Install: ./install clock (dev by default)._
- Gradle: :clock / dir: clock/
- Package roots present: ui, data, domain, platform, intents, service, widget, sync
- Entry files: MainActivity.kt (phone launcher + system AlarmClock intent router), Route.kt, Navigation.kt, ui/WearMainActivity.kt (watch Clock), ui/WearAlarmActivity.kt (watch Alarm), ui/WearTimerActivity.kt (watch Timer), ui/WearStopwatchActivity.kt (watch Stopwatch)
- Deps: :library:widgets, :library:room, :library:wearlink, :library:log, :library:xr, Wear Compose (material + foundation)
- Metadata: metadata_data/clock.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline clock — alarms (exact, survive reboot pre-unlock), timer, stopwatch, world clock, analog widget; answers system alarm/timer intents so assistants can set them.
**Key features:**
- Alarms with full-screen lockscreen surface, interactive ringing banner/notification (tap to open, Snooze, Dismiss), and sound service; timer + stopwatch controllable from notifications
- World-clock city picker; analog Glance widget (`AnalogClockGlanceWidget` + `AnalogClockWidgetProvider` receiver)
- Assistant `intents/` (`SetAlarm` / `SetTimer`) wired to the same schedulers as the UI
**Architecture / data-flow:** `ui/` tab pages (phone: four sibling tabs — clock (main clock face above world clocks) / alarms / timer / stopwatch — with a horizontal swipe on the content region switching between the clock and alarm routes only, the bottom bar staying still) → `platform/ClockViewModel` (+ `ClockUiContract`) → `data/ClockRepository` over Room; scheduling via `platform/AlarmScheduler` → `AlarmReceiver` → `AlarmActivity` + `service/AlarmSoundService`, re-armed by `BootReceiver`. Alarm, timer, and stopwatch actions arrive from notifications via `*ActionReceiver`s.
**Entry points + reading order:** `Route` (clock/alarm swipe group plus timer/stopwatch tabs) → `MainActivity.kt` → `Navigation.kt` → `ui/ClockTabs.kt` → `platform/ClockViewModel.kt` → `platform/AlarmScheduler.kt`.

## One module, per-form-factor APKs (phone + watch)
This module builds dedicated phone (`-PformFactor=phone`) and watch (`-PformFactor=watch`) APKs with the same `applicationId = "com.vayunmathur.clock"` and signing, as the WearLink handshake requires.
- **Phone APK** uses `src/main/AndroidManifest.xml`: `MainActivity` is the sole `MAIN`/`LAUNCHER` entry and hosts the four-tab phone UI; the four watch activities stay `exported="false"` with no launcher filters.
- **Watch APK** overlays `src/watch/AndroidManifest.xml` and `src/watch/res/` via `common-conventions-app`: `MainActivity` drops `LAUNCHER` (staying exported for system AlarmClock intents and Wear Tile taps, routing via `FormFactor` to the matching standalone watch activity), and four separate, disconnected `MAIN`/`LAUNCHER` activities appear in the Wear OS launcher — **Clock** (`ui/WearMainActivity`, `@mipmap/ic_launcher`), **Alarm** (`ui/WearAlarmActivity`, `@mipmap/ic_launcher_alarm`), **Timer** (`ui/WearTimerActivity`, `@mipmap/ic_launcher_timer`), and **Stopwatch** (`ui/WearStopwatchActivity`, `@mipmap/ic_launcher_stopwatch`) — each with its own `taskAffinity` (`com.vayunmathur.clock.watch.*`) and `launchMode="singleTask"`.
- Boot restore is split on `FormFactor`: `platform/BootReceiver` (phone) and `platform/WearBootReceiver` (watch).

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the phone UI (the banner and `Navigation` column) in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the clock UI renders in a spatial panel; everywhere else it renders directly, unchanged. The watch routing in `MainActivity.onCreate` runs before any of this, so the watch experience is untouched.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.clock.WearClockProtocol`; the golden-JSON tests in this module pin the shared code's wire format.
- Snapshot + watch-state sync: conduit data items (`/clock/snapshot` phone -> watch, `/clock/watch-state` watch -> phone)
- Sync request: conduit message (`/clock/request-sync`), watch -> phone only
- **Transport: Watch conduit client** — phone side `sync/WearClockSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `clock`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; snapshots republish on conduit `Connected` and on alarm/world-clock changes.
- **Push triggers:** the publish also runs on the phone Watch app's scheduled sync-trigger intent (`sync/ConduitSyncTriggerReceiver`, exported only under the `CONDUIT` signature permission, inert on watches, invoking `WearClockSync.awaitBoundAndPublish()` — no UI, no prompt). Data arriving while the receiving process is dead lands in the conduit host's persistent store and replays on registration.
- **Open on phone:** the watch request (`/<appId>/open-on-phone` conduit message; camera: `OPEN_ON_PHONE` op) is handled live by the sync message listener when this app is registered, and otherwise the phone conduit host broadcasts `OpenOnPhoneContract.ACTION` (package-addressed, `CONDUIT` signature permission) to `sync/OpenOnPhoneReceiver`, which launches the main activity as a new task — no phone process needs to be running first.

## Watch experience (in this module)
- Four standalone, disconnected watch launcher apps extend `ui/WearClockShellActivity` (a `WearShellActivity` base that gates upfront via `WearPermissionsGate` on `POST_NOTIFICATIONS` (API 33+), `ExactAlarms`, and `FullScreenIntent` (API 34+), and warms `WearClockStore`, `WatchRingNotifier`, and `WearLinkBridge`), with zero cross-app navigation between them; Back or swipe-to-dismiss at any root exits that app cleanly:
  - **Clock** (`ui/WearMainActivity` → `ui/WearHomeScreen`): current local time and date above the synced world-clock list, plus an "Open on phone" action to manage world clocks on the paired phone.
  - **Alarm** (`ui/WearAlarmActivity` → `ui/WearAlarmRoute` → `ui/WearAlarmsScreen` + `ui/WearAlarmDetailScreen`): synced alarms armed on the watch by `platform/WatchAlarmScheduler` (armed proof in `domain/WearAlarmState.kt`), pushing `WearAlarmRoute.Detail(alarmId)` within its own task.
  - **Timer** (`ui/WearTimerActivity` → `ui/WearTimersScreen`): watch-native countdown timers (`platform/WatchTimerScheduler`, `domain/WatchTimerState.kt`).
  - **Stopwatch** (`ui/WearStopwatchActivity` → `ui/WearStopwatchScreen`): watch-native stopwatch with laps (`domain/WatchTimerState.kt`).
- Watch state persists atomically in device-protected storage via `data/WearClockStore` (`wear-clock.json`, Direct Boot aware); `ui/WearRingActivity` + `service/WearRingService` + `platform/WatchRingNotifier` are the ringing surface.
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:clock:metadata` into `metadata_data/photos/clock/wear/`; phone shots use the `phone` bucket.
**Gotchas:**
- Alarm scheduling must work before first unlock — test the boot path, not just in-app
- Notification action receivers and the sound service are the timer/stopwatch control plane; UI pages are views onto the same state
- The filename is `TimerReciever.kt`, spelled as-is — do NOT rename (receivers are manifest-registered)

## Key files
### Root — entry + navigation
- com/vayunmathur/clock/MainActivity.kt
- com/vayunmathur/clock/Navigation.kt — `rememberLoadingNavBackStack` startup `Route.Loading` gated per active start tab (`ClockViewModel.readinessForTab`: alarms for Alarm, timers for Timer, `worldClockCities` + `cities.bin` for Clock) while preserving tab and dialog/settings deep links
- com/vayunmathur/clock/Route.kt — `Loading` startup route, four tab routes, settings, and dialog destinations
### data/ — Room store & preferences
- com/vayunmathur/clock/data/ClockDatabase.kt
- com/vayunmathur/clock/data/ClockRepository.kt
- com/vayunmathur/clock/data/ClockPrefs.kt — single preferences owner over `DataStoreUtils` (`datastore_default.preferences_pb`, with corruption recovery and value bounds/defaults for alarm defaults, stopwatch state, and world-clock city ordering)
### platform/ — ViewModel, schedulers, receivers
- com/vayunmathur/clock/platform/ClockViewModel.kt — exposes per-tab readiness (`hasLoadedAlarms`, `hasLoadedTimers`, `hasLoadedWorldClock`, `readinessForTab`/`isReadyForTab`, plus combined `hasLoaded`) and lazy-loads `assets/cities.bin` on demand via `ensureCitiesLoaded()`
- com/vayunmathur/clock/platform/ClockUiContract.kt
- com/vayunmathur/clock/platform/AlarmScheduler.kt
- com/vayunmathur/clock/platform/AlarmReceiver.kt
- com/vayunmathur/clock/platform/AlarmActionReceiver.kt — handles ringing-alarm notification Dismiss and Snooze actions (stops sound service, cancels ringing notifications, clears/schedules snooze, finishes open `AlarmActivity`)
- com/vayunmathur/clock/platform/AlarmActivity.kt
- com/vayunmathur/clock/platform/BootReceiver.kt — re-arm alarms on boot and on MY_PACKAGE_REPLACED (app update / Android 15 unarchive, which fires no boot broadcast) (gated to phones)
- com/vayunmathur/clock/platform/NotificationUtils.kt — notification channels plus shared ringing-alarm PendingIntents, Snooze/Dismiss actions, and ring cleanup
- com/vayunmathur/clock/platform/StopwatchActionReceiver.kt
- com/vayunmathur/clock/platform/StopwatchNotificationHelper.kt
- com/vayunmathur/clock/platform/TimerActionReceiver.kt
- com/vayunmathur/clock/platform/TimerReciever.kt — spelled as-is, do not rename
- com/vayunmathur/clock/platform/WorldClockCities.kt
### service/ — alarm sound
- com/vayunmathur/clock/service/AlarmSoundService.kt
- com/vayunmathur/clock/service/WearRingService.kt — watch ringing foreground service (mediaPlayback, Direct Boot aware)
### ui/ + ui/components/ + ui/dialogs/ — tab pages and controls
- com/vayunmathur/clock/ui/ClockTabs.kt — four route tabs (`TabbedPagerScaffold(loadingRoute = Route.Loading, loadingTabRoute = ...)`) and `LoadingPage()` entry; `CLOCK_SWIPE_PAGES` (clock, alarms) is the swipe-between-routes group on its content region
- com/vayunmathur/clock/ui/ClockLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (`LazyListScaffold` with `isRefreshing = true`, `refreshEnabled = false`, settings action, add-alarm FAB, and clean empty content)
- com/vayunmathur/clock/ui/ClockPage.kt
- com/vayunmathur/clock/ui/ClockScreen.kt
- com/vayunmathur/clock/ui/AlarmPage.kt
- com/vayunmathur/clock/ui/AlarmScreen.kt
- com/vayunmathur/clock/ui/AlarmSettingsPage.kt
- com/vayunmathur/clock/ui/TimerPage.kt
- com/vayunmathur/clock/ui/TimerScreen.kt
- com/vayunmathur/clock/ui/StopwatchPage.kt
- com/vayunmathur/clock/ui/StopwatchScreen.kt
- com/vayunmathur/clock/ui/FullscreenRevokedBanner.kt
- com/vayunmathur/clock/ui/components/AlarmCard.kt
- com/vayunmathur/clock/ui/components/AlarmOptionControls.kt
- com/vayunmathur/clock/ui/components/AlarmRingingScreen.kt
- com/vayunmathur/clock/ui/components/KeypadButton.kt
- com/vayunmathur/clock/ui/components/KeypadRow.kt
- com/vayunmathur/clock/ui/components/LapRow.kt
- com/vayunmathur/clock/ui/components/TimerCard.kt
- com/vayunmathur/clock/ui/components/TimerKeypadContent.kt
- com/vayunmathur/clock/ui/components/TimerNotification.kt
- com/vayunmathur/clock/ui/components/TimeUnitDisplay.kt
- com/vayunmathur/clock/ui/dialogs/NewAlarmDialog.kt
- com/vayunmathur/clock/ui/dialogs/NewTimerDialog.kt
- com/vayunmathur/clock/ui/dialogs/SelectTimeZonesDialog.kt
### sync/ — wear companion sync
- com/vayunmathur/clock/sync/WearClockSync.kt — phone conduit client node; snapshot publish, watch-state receive, request-sync handling
- com/vayunmathur/clock/sync/WearLinkBridge.kt — watch conduit client node; snapshot receive + watch arming reconcile, watch-state publish
### Watch experience (ui/ + platform/ + data/ + domain/)
- com/vayunmathur/clock/ui/WearClockShellActivity.kt — shared WearShellActivity base for the four standalone watch apps
- com/vayunmathur/clock/ui/WearMainActivity.kt — watch Clock launcher (local clock + world clocks)
- com/vayunmathur/clock/ui/WearAlarmActivity.kt, WearAlarmRoute.kt — watch Alarm launcher + detail route
- com/vayunmathur/clock/ui/WearTimerActivity.kt — watch Timer launcher
- com/vayunmathur/clock/ui/WearStopwatchActivity.kt — watch Stopwatch launcher
- com/vayunmathur/clock/ui/WearHomeScreen.kt, WearAlarmsScreen.kt, WearAlarmDetailScreen.kt, WearTimersScreen.kt, WearStopwatchScreen.kt, WearRingActivity.kt, WearRingScreen.kt
- com/vayunmathur/clock/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
- com/vayunmathur/clock/platform/WearBootReceiver.kt — watch boot/package-replaced/timezone restore (gated to watches)
- com/vayunmathur/clock/platform/WatchAlarmScheduler.kt, WatchAlarmReceiver.kt, WatchTimerScheduler.kt, WatchTimerReceiver.kt, WatchRingNotifier.kt
- com/vayunmathur/clock/data/WearClockStore.kt
- com/vayunmathur/clock/domain/WearAlarmState.kt, WatchTimerState.kt
### intents/ + widget/ — exported intent contract, assistant hooks, and widgets
- com/vayunmathur/clock/intents/ClockIntentContract.kt — validated contract for exported `MainActivity` (`SET_ALARM`/`SET_TIMER`/`SHOW_ALARMS`), assistant intents, and boot/system receiver action allowlists
- com/vayunmathur/clock/intents/SetAlarmIntent.kt
- com/vayunmathur/clock/intents/SetTimerIntent.kt
- com/vayunmathur/clock/widget/AnalogClockGlanceWidget.kt — widget + `AnalogClockWidgetProvider` receiver

## Verify (this module only)
```
./gradlew :clock:compileDevKotlin
./gradlew :clock:lint
./gradlew :clock:checkMetadata
```
- Wear Tile: `service/ClockTileService` (a `MaTileService` in `:library:weartiles`) renders the next enabled alarm (or the time with `No alarms`) from `WearClockStore`; the store requests a tile update on every new snapshot and arming/snooze update, plus 15-minute freshness. Tap opens `WearMainActivity`.
