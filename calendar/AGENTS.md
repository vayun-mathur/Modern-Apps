# AGENTS.md — calendar/ (':calendar')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `calendar/` + allowed shared modules. Do not root-scan.

_Install: ./install calendar (dev by default)._
- Gradle: :calendar / dir: calendar/
- Package roots present: ui, data, domain, platform, intents, service, sync, widget
- Entry files: MainActivity.kt (sole launcher; routes watches to ui/WearMainActivity), ui/WearMainActivity.kt
- Deps: :library:widgets, :library:wearlink, :library:weartiles, :library:xr, Wear Compose (material + foundation)
- Metadata: metadata_data/calendar.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Fully offline Material You calendar — works with on-device calendars, no account; acts as the system calendar so dates/events from other apps open here.
**Key features:**
- Month/year/pager/agenda/month-agenda views (with continuous multi-day spanning bars across Month, Month+Agenda, Week/WorkWeek/Day all-day rows, and Summary grids, plus a responsive 12-month Year view with per-calendar colored day dots and buffered full-year instance queries), event CRUD with recurrence (`RRule`), timezones, per-calendar colors
- A visible local default calendar (`Calendar.ensureWritableCalendars`, named from `R.string.default_calendar_name`) is created on load when no writable calendar exists, so first-launch event saves always have a real calendar to land in
- Adaptive tablet & wide-screen layouts: `ListPage` detail placeholder (`ui/CalendarDetailPlaceholder`) on two-pane medium/expanded windows, permanent side calendar/view sidebar on wide panes (`>= 720dp`), side-by-side Month + Agenda and 4x3 Year view grids on wide panes (`>= 600dp`, 3x4 on phones), and `DesktopMaxWidthContainer` on Settings, Holiday Calendars, Import ICS, Agenda, and `DetailScaffold` event detail/editor screens
- `.ics` import (files shared from anywhere) + export; holiday calendars via generated data (`scripts/calendar`) — the holiday screen loads bundled assets asynchronously on `Dispatchers.IO` and toggles each country: single-language countries enable/disable directly, multi-language countries open the language picker when toggled on and simply disable when toggled off
- Exact-alarm reminders rescheduled after reboot (`ReminderScheduler` + `BootReceiver`)
- Self-refreshing Glance widgets (agenda + month); validated exported IPC (`intents/CalendarIntentContract`) and assistant read/add (`intents/GetIntent`, `intents/InsertIntent`)
**Architecture / data-flow:** `ui/` screens + `ui/dialogs/` editors → `platform/CalendarViewModel` (+ `CalendarUiContract`, `SavedStateHandle` date persistence) → `data/` models (`Calendar`/`Event`/`Instance`/`ReminderMirror`/`CalendarPrefs`); reminders flow ViewModel → `platform/ReminderScheduler` → `platform/ReminderReceiver` → notification, re-armed on boot. Startup holds `Route.Loading` (`ui/CalendarLoadingScreen.kt`, keeping the month/year top bar, layout switcher, Today/Settings actions, and add FAB visible inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` with a clean empty body) via `rememberLoadingNavBackStack` until `CalendarViewModel.hasLoaded` flips true after the lightweight calendars + visibility query finishes, then crossfades (`LoadingPage()`) to `Route.Calendar` while preserving any deep links or App Info settings routes above it. `CalendarViewModel.loadData()` starts the full events + reminders scan (`Event.queryAllEventsParallelOrNull`, running the Events and Reminders cursors concurrently) in parallel in the background; `CalendarViewModel.visibleInstances` filters windowed `CalendarContract.Instances` rows directly by `Instance.calendarID` so home views render immediately from `Instance` fields without waiting for the full event table, and `EventScreen`/`EditEventScreen` fall back to `Event.queryEventByIdParallel` for single-event deep links or fast taps before `eventsLoaded` becomes true.
**Entry points + reading order:** `MainActivity.kt` → `ui/CalendarScreen.kt` → `platform/CalendarViewModel.kt` → `data/Event.kt` + `data/Instance.kt` + `data/CalendarPrefs.kt` → `domain/RRule.kt` → `platform/ReminderScheduler.kt` → `intents/CalendarIntentContract.kt`.

## One APK, two form factors (phone + watch)
This module is the single Calendar APK for phones and watches: same
`applicationId = "com.vayunmathur.calendar"` and signing on both, as the
WearLink handshake requires. The manifest declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), plus
touchscreen not-required and
`com.google.android.wearable.standalone=false`; distribution is
sideload/F-Droid, not Play's watch channel, so the APK installs on
phones and watches alike. `platform/FormFactor.kt`
reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the
sole launcher entry) forwards watches to `ui/WearMainActivity` before
any phone state loads; phones get the month/agenda UI. The phone
`platform/BootReceiver` and `platform/ReminderReceiver` each gate on
`FormFactor` and return immediately on a watch.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `CalendarAppContent` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the calendar UI renders in a spatial panel; everywhere else it renders directly, unchanged. The watch routing in `MainActivity.onCreate` runs before any of this, so the watch experience is untouched.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.calendar.WearCalendarProtocol`; the golden-JSON tests in this module pin the shared code's wire format.
- Snapshot + watch-state sync: conduit data items (`/calendar/snapshot` phone -> watch, `/calendar/watch-state` watch -> phone)
- Sync request and event delete: conduit messages (`/calendar/request-sync`, `/calendar/op` with a delete-event op the phone applies to the provider), watch -> phone only
- **Transport: Watch conduit client** — phone side `sync/WearCalendarSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `calendar`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; snapshots republish on conduit `Connected` and on calendar changes. `FormFactor` picks the side at runtime, so only one of the two nodes runs on a given device.
- **Push triggers:** the publish also runs on the phone Watch app's scheduled sync-trigger intent (`sync/ConduitSyncTriggerReceiver`, exported only under the `CONDUIT` signature permission, ignored on watches, invoking `WearCalendarSync.get(context).awaitBoundAndPublish()` inside `goAsync()` — no UI, no prompt). Data arriving while the receiving process is dead lands in the conduit host's persistent store and replays on registration.
- **Open on phone:** the watch request (`/calendar/open-on-phone` conduit message carrying `"<eventId>:<startMillis>"`) is handled live by the sync message listener when this app is registered, and otherwise the phone conduit host broadcasts `OpenOnPhoneContract.ACTION` (package-addressed, `CONDUIT` signature permission) to `sync/OpenOnPhoneReceiver`, which launches `MainActivity` as a new task — no phone process needs to be running first — and `MainActivity`/`platform/IntentRouting` deep-links `OpenOnPhoneContract.EXTRA_ENTITY_ID` to the matching occurrence.
**Watch experience:**
- `ui/WearMainActivity` (a `WearShellActivity`, `launchMode="singleTask"`) routes `ui/WearRoute` over the agenda (`ui/WearAgendaScreen`, formatting in `ui/WearAgendaFormat`) and event detail (`ui/WearEventScreen`: read-only fields plus Open on phone and, for modifiable calendars while connected, a Delete event button that removes the occurrence on recurring events via `EXDATE`/`RDATE` or deletes non-recurring events on the phone over the conduit), rendered from `data/WearCalendarStore` (atomically persisted, monotonic `wear-calendar-snapshot.json`); sectioning is `domain/wearAgenda`. The watch has no event editing or RSVP and no manual sync action; snapshots arrive automatically over the conduit (and `WearLinkBridge` requests a sync on connect when unsynced).
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:calendar:metadata` into `metadata_data/photos/calendar/wear/`; phone shots use the `phone` bucket.
**Gotchas:**
- `util/` is NOT a closed package root — don't add more files there
- Holiday data is generated by `scripts/calendar`, not hand-written — regenerate, don't edit
- Reminder alarms must be re-registered on boot; test the `BootReceiver` path, not just in-app scheduling
- Phone and watch share one APK and one signing identity: never split the watch experience back into a separate module or applicationId, or the WearLink handshake breaks

## Key files
### Root — entry and navigation
- com/vayunmathur/calendar/MainActivity.kt
- com/vayunmathur/calendar/Route.kt
- com/vayunmathur/calendar/Navigation.kt
### data/ — calendar/event/instance models and preferences
- com/vayunmathur/calendar/data/Calendar.kt — provider calendar rows plus local-calendar creation (`insertLocalCalendar`) and the no-writable-calendar default (`ensureWritableCalendars`)
- com/vayunmathur/calendar/data/CalendarPrefs.kt — sole DataStore + SharedPreferences owner with corruption recovery
- com/vayunmathur/calendar/data/Event.kt
- com/vayunmathur/calendar/data/HolidayData.kt — bundled holiday assets; `languagesByCountry` resolves every country's languages in one pass
- com/vayunmathur/calendar/data/Instance.kt
- com/vayunmathur/calendar/data/ReminderMirror.kt
### domain/ — pure recurrence, date formatting, ICS export, year grid math
- com/vayunmathur/calendar/domain/RRule.kt — recurrence expansion
- com/vayunmathur/calendar/domain/RecurrenceParams.kt
- com/vayunmathur/calendar/domain/IcsExport.kt
- com/vayunmathur/calendar/domain/DateFormats.kt
- com/vayunmathur/calendar/domain/YearCalendarMath.kt — pure 12-month 6x7 mini-month grid computation, multi-day per-calendar day color aggregation, and buffered full-year query day bounds
### platform/ — ViewModel, reminders, routing, holiday management
- com/vayunmathur/calendar/platform/CalendarViewModel.kt
- com/vayunmathur/calendar/platform/CalendarProviderOps.kt
- com/vayunmathur/calendar/platform/CalendarUiContract.kt
- com/vayunmathur/calendar/platform/IntentRouting.kt
- com/vayunmathur/calendar/platform/ReminderScheduler.kt
- com/vayunmathur/calendar/platform/ReminderReceiver.kt
- com/vayunmathur/calendar/platform/BootReceiver.kt
- com/vayunmathur/calendar/platform/HolidayCalendarManager.kt — holiday calendar add/remove in the system provider; `HolidayToggleAction` decision (on disables, single-language off enables directly, multi-language off opens the picker) and picker pre-selection (live calendar language, then session-remembered language)
### ui/ + ui/dialogs/ — views and editors
- com/vayunmathur/calendar/ui/CalendarLoadingScreen.kt — startup `Route.Loading` screen keeping top bar, month/view controls, and FAB visible while `hasLoaded` is false
- com/vayunmathur/calendar/ui/CalendarDetailPlaceholder.kt — two-pane detail placeholder for medium/expanded windows
- com/vayunmathur/calendar/ui/CalendarWideSidebar.kt — permanent view/calendar sidebar on expanded wide panes
- com/vayunmathur/calendar/ui/CalendarStateSavers.kt — `Saver` instances for `rememberSaveable` across dates, times, rules, and reminder lists
- com/vayunmathur/calendar/ui/CalendarScreen.kt
- com/vayunmathur/calendar/ui/CalendarMonthView.kt
- com/vayunmathur/calendar/ui/CalendarYearView.kt — responsive horizontal-paging Year view (3x4 on phones, 4x3 on wide panes) with full-year buffered instance queries
- com/vayunmathur/calendar/ui/YearMiniMonthCard.kt — Material 3 mini-month card with Today/selected highlights and up to 3 per-calendar event dots per day
- com/vayunmathur/calendar/ui/MonthWeekRow.kt — single week row in the month grid with continuous multi-day/all-day spanning bars
- com/vayunmathur/calendar/ui/CalendarPagerView.kt
- com/vayunmathur/calendar/ui/AgendaView.kt
- com/vayunmathur/calendar/ui/MonthAgendaView.kt
- com/vayunmathur/calendar/ui/WeekHeaderRow.kt
- com/vayunmathur/calendar/ui/HourScale.kt
- com/vayunmathur/calendar/ui/EventPositioner.kt
- com/vayunmathur/calendar/ui/EventSpanPositioner.kt — multi-day horizontal span clipping and greedy lane packing
- com/vayunmathur/calendar/ui/SpanningEventBar.kt — continuous horizontal bar composable with continuation-aware corner shapes
- com/vayunmathur/calendar/ui/CalendarSelector.kt
- com/vayunmathur/calendar/ui/CalendarViewHelpers.kt
- com/vayunmathur/calendar/ui/EditEventScreen.kt
- com/vayunmathur/calendar/ui/EditEventRow.kt
- com/vayunmathur/calendar/ui/EditEventDateTime.kt
- com/vayunmathur/calendar/ui/EditEventReminders.kt
- com/vayunmathur/calendar/ui/EventScreen.kt
- com/vayunmathur/calendar/ui/HolidayCalendarsScreen.kt
- com/vayunmathur/calendar/ui/IcsImport.kt
- com/vayunmathur/calendar/ui/ImportIcsScreen.kt
- com/vayunmathur/calendar/ui/SettingsScreen.kt
- com/vayunmathur/calendar/ui/SummaryEventItem.kt
- com/vayunmathur/calendar/ui/SummaryGrid.kt
- com/vayunmathur/calendar/ui/dialogs/RecurrenceDialog.kt
- com/vayunmathur/calendar/ui/dialogs/RecurrenceRuleBuild.kt
- com/vayunmathur/calendar/ui/dialogs/RecurrenceDates.kt
- com/vayunmathur/calendar/ui/dialogs/RecurrenceDialogComponents.kt
- com/vayunmathur/calendar/ui/dialogs/CalendarPickerDialog.kt
- com/vayunmathur/calendar/ui/dialogs/CalendarSetDateDialog.kt
- com/vayunmathur/calendar/ui/dialogs/SettingsAddCalendarDialog.kt
- com/vayunmathur/calendar/ui/dialogs/SettingsChangeColorDialog.kt
- com/vayunmathur/calendar/ui/dialogs/SettingsDefaultRemindersDialog.kt
- com/vayunmathur/calendar/ui/dialogs/SettingsDeleteCalendarDialog.kt
- com/vayunmathur/calendar/ui/dialogs/SettingsRenameCalendarDialog.kt
- com/vayunmathur/calendar/ui/dialogs/TimezonePickerDialog.kt
### sync/ — wear companion sync (both sides, one APK)
- com/vayunmathur/calendar/sync/WearCalendarSync.kt — phone conduit client node; snapshot publish, watch-state receive, request-sync handling
- com/vayunmathur/calendar/sync/WearLinkBridge.kt — watch conduit client node; snapshot receive into the store, watch-state publish
### Watch experience (ui/ + data/ + domain/ + platform/)
- com/vayunmathur/calendar/ui/WearMainActivity.kt — watch entry (`WearShellActivity`, agenda + event detail from the synced store)
- com/vayunmathur/calendar/ui/WearRoute.kt, WearAgendaScreen.kt, WearAgendaFormat.kt, WearEventScreen.kt
- com/vayunmathur/calendar/data/WearCalendarStore.kt — persisted watch snapshot (`wear-calendar-snapshot.json`)
- com/vayunmathur/calendar/domain/WearAgenda.kt — today/upcoming sectioning for the watch agenda
- com/vayunmathur/calendar/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
### widget/ + intents/ — widgets and validated IPC
- com/vayunmathur/calendar/widget/CalendarGlanceWidget.kt — agenda Glance widget + `CalendarGlanceWidgetReceiver`
- com/vayunmathur/calendar/widget/CalendarMonthGlanceWidget.kt — month Glance widget + `CalendarMonthGlanceWidgetReceiver`
- com/vayunmathur/calendar/intents/CalendarIntentContract.kt — validated contract for exported activity deep-links, ICS URIs, and Assistant insert data
- com/vayunmathur/calendar/intents/GetIntent.kt
- com/vayunmathur/calendar/intents/InsertIntent.kt

## Verify (this module only)
```
./gradlew :calendar:compileDevKotlin
./gradlew :calendar:lint
./gradlew :calendar:checkMetadata
```
- Wear Tile: `service/CalendarTileService` (a `MaTileService` in `:library:weartiles`) renders the next upcoming event from `WearCalendarStore`; the store requests a tile update on every new snapshot, plus 15-minute freshness. Tap opens `WearMainActivity`.
