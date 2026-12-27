# AGENTS.md — todo/ (':todo')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `todo/` + allowed shared modules. Do not root-scan.

_Install: ./install todo (dev by default)._
- Gradle: :todo / dir: todo/
- Package roots present: ui, data, domain, platform, sync, notifications, widget, service, intents
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt, Navigation.kt, TodoApplication.kt, ui/WearMainActivity.kt
- Dialog routes: `Route` dialog destinations (list edit/delete, todo delete/move, bulk move/date, import confirm, digest time) are `DialogPage()` entries in Navigation.kt rendering stateless content from `ui/dialogs/`; sheet-nested pickers and the quick-add paste confirm remain local (see DIALOG LOCAL EXCEPTION markers in those files)
- Deps: :library:room, :library:widgets, :library:wearlink, :library:log, :library:xr, Wear Compose (material + foundation)
- Metadata: metadata_data/todo.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline task manager: lists, smart views (including Habits and Grocery), subtasks, priorities, timed due dates, repeats, reminders, natural-language quick add, widgets, calendar mirror, import/export, and E2EE sync via EverySync. A habit is a recurring task (`recurrence != null`); its completions are kept as local history so streaks survive the roll-forward.
**Architecture / data-flow:** `ui/` (stateless `*Screen` + binding `*Page`) → `platform/TodoViewModel` / `platform/TodoEditor` → `data/TodoRepository` over Room (`Todo`, `TodoList`, `SyncSnapshot`, `HabitLog`). Pure logic lives in `domain/` (no Android): `TodoQuery` (views/sort/groups), `QuickAddParser`, `Recurrence`, `Completion`, `Habits` (streaks/rates from logged days), `HabitHeatmap` (12-week aggregate and per-habit calendar grids), `Grocery` (quantity/unit parsing from titles), `Positions`, `DueDates`, `format/` (todo.txt, CSV, VTODO). `platform/TodoBackground` (started by `TodoApplication`) reacts to any data change: reminder alarms, digest, per-list channels, widgets, calendar mirror.
**Entry points + reading order:** `Route` (`Loading` / `TodoList` / `TodoDetail` / `Settings` / dialog routes) → `Navigation.kt` → `ui/TodoShell` → `ui/TodoLoadingScreen` / `ui/TodoListPage` → `platform/TodoViewModel` → `domain/TodoQuery` → `data/TodoRepository` → `sync/RelayTodoProvider`. `Navigation` starts at `Route.Loading` (`TodoLoadingScreen`) until `TodoViewModel.hasLoaded` flips true once Room queries (todos, lists, habit logs) and the batched startup settings snapshot (`TodoSettings.startupSnapshot`: default view, default sort, showCompleted) load, then resolves in place to `Route.TodoList(defaultView.key)`; `TodoRepository.maintain()` runs on `io` only after `hasLoaded` flips true so startup reads do not contend with maintenance writes. On expanded windows (`isExpandedWidth()`), `TodoShell` shows a permanent 280dp views panel beside the two-pane list-detail `MainNavigation` (using `TodoDetailPlaceholder` until a task is selected, highlighting the active row in `TodoListScreen`, and replacing detail routes via `pushOrReplace`). `MainActivity` and `OpenOnPhoneReceiver` validate incoming launch/share/open-on-phone intents through `intents/LaunchIntentContract`.

## One APK, two form factors (phone + watch)
This module is the single Todo APK for phones and watches: same
`applicationId = "com.vayunmathur.todo"` and signing on both, as the
WearLink handshake requires. The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), plus
touchscreen not-required and
`com.google.android.wearable.standalone=false`; distribution is
sideload/F-Droid, not Play's watch channel, so the APK installs on
phones and watches alike. `platform/FormFactor.kt`
reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the
sole launcher entry) forwards watches to `ui/WearMainActivity` before
any phone state loads; phones get the list UI. Phone-only work gates
on the same signal: `TodoApplication` skips `TodoBackground` on a
watch, and `notifications/BootReceiver` early-returns there.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the todo UI renders in a spatial panel; everywhere else it renders directly, unchanged. The watch routing in `MainActivity.onCreate` runs before any of this, so the watch experience is untouched.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.todo.WearTodoProtocol`; the golden-JSON tests in this module pin the shared code's wire format.
- Catalog + page snapshots: conduit data items (`/todo/catalog`, `/todo/page/<pageKey>/<offset>`, phone -> watch; paginated, PAGE_SIZE tasks per page, carrying bounded `ackedOpIds` for applied/terminal watch ops; watch also accepts legacy `/todo/page`)
- Page/sync requests: conduit messages (`/todo/request-page`, `/todo/request-sync`, watch -> phone)
- Watch-originated ops: conduit message (`/todo/op`: SET_DONE incl. repeating-task roll-forward on the phone, SNOOZE_HOUR/SNOOZE_TOMORROW with explicit target `reminderAt`, QUICK_ADD parsed by the phone's QuickAddParser and idempotent on `syncId`, EDIT title/due/priority, DELETE with watch-side confirmation; deduplicated by `opId` behind a `Mutex`)
- **Transport: Watch conduit client** — phone side `sync/WearTodoSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `todo`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; the catalog and tracked pages (falling back to the default view when none are tracked) republish on conduit `Connected` and on todo/list changes, and pending watch ops flush on `Connected`.
- **Push triggers:** the publish also runs on the phone Watch app's scheduled sync-trigger intent (`sync/ConduitSyncTriggerReceiver`, exported only under the `CONDUIT` signature permission, inert on watches via `FormFactor.isWatch`, awaiting `WearTodoSync.awaitBoundAndPublish()` inside `goAsync()` — no UI, no prompt). Data arriving while the receiving process is dead lands in the conduit host's persistent store and replays on registration.
- **Open on phone:** the watch request (`/<appId>/open-on-phone` conduit message; camera: `OPEN_ON_PHONE` op) is handled live by the sync message listener when this app is registered, and otherwise the phone conduit host broadcasts `OpenOnPhoneContract.ACTION` (package-addressed, `CONDUIT` signature permission) to `sync/OpenOnPhoneReceiver`, which launches the main activity as a new task — no phone process needs to be running first.

## Watch experience (in this module)
- `ui/WearMainActivity` (a `WearShellActivity`) routes `ui/WearRoute` over home (the phone drawer's view index) / task pages / task detail / quick-add / edit / delete-confirm, mirroring the phone `Route` (detail routes carry the task syncId, the cross-device identity). Settings, search, sort, manual reorder, bulk selection, list/tag/section editing, recurrence and reminder-offset editing, blocked-by/estimates, and subtask creation stay on the phone; existing subtasks show and can be checked off.
- Watch state persists in `data/WearTodoStore` (catalog, visited pages, and pending watch-originated ops written atomically off-main via `AtomicJsonFile` in app-private files); the watch renders fully offline, triggers `TodoTileService` refresh on snapshots and local queued ops, and drops a pending op when `ackedOpIds` or a refreshed page reflects it.
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:todo:metadata` into `metadata_data/photos/todo/wear/`; phone shots use the `phone` bucket.
**Gotchas:**
- Relay envelopes (`sync/RelayEnvelopes.kt`) mirror everysync's `RemoteTodo` / `RemoteTodoList` field-for-field. Never rename a key; new fields need defaults (encodeDefaults is off, so hashes of existing envelopes stay identical). Update both sides together.
- Lists sync on their own `todolists:<vault>` channel so pre-list builds never see them as tasks.
- All-day `dueAt` is **local** midnight. The Material date picker speaks UTC midnight — go through `DueDates.fromPickerMillis` / `toPickerMillis` (or `ui/TodoDatePickerDialog`).
- Editor writes run on `TodoRepository.appScope` and flush on close; a new task is only inserted once it has a title (`platform/TodoEditor`).
- Completing a repeating task rolls the same row forward (`domain/Completion`), it does not create a copy.
- Habit history: completing a recurring task for real logs one `HabitLog` row (todoSyncId, local date, completedAt; unique per task+day) via `TodoRepository.recordHabitCompletion` — called from `TodoRepository.setDone` (list/widget/intent/reminder and watch-originated ops applied on the phone) and from `TodoEditor.setDone` (the editor completes on its own state and flushes through `upsert`, not `setDone`). `HabitLog` is local-only: it is never added to relay envelopes (`sync/RelayEnvelopes.kt`) or sync snapshots. `TodoView.Habits` (key `habits`, in `smartViews` and the drawer with counts) shows recurring tasks with an aggregate 12-week `HabitHeatmapCard` at the top when at least one recurring habit exists (`domain/HabitHeatmap.aggregate`); row meta shows the current streak from logs supplied through `TodoViewModel` state. `TodoDetailScreen` shows a per-habit `HabitHeatmapCard` (`domain/HabitHeatmap.forHabit`) with current streak, best streak, 28-day completion rate, and completed/missed/unscheduled 12-week cells whenever `recurrence != null`. The Habits view stays phone-only: `sync/WearTodoSync` does not publish it to the watch, but a watch completion of a recurring task still creates the log on the phone via the shared `setDone` path.
- Grocery view: `TodoView.Grocery` (key `groceries`, in `smartViews` and the drawer with open count, cart icon) shows open tasks plus those completed today that are tagged `grocery` (case-insensitive) or belong to a list named Grocery/Groceries/Shopping (case-insensitive, trimmed); filtering and grouping by list live in `TodoQuery` (`inGrocery`/`isGrocery`, `GroupKey.ListGroup`), and a future `startAt` does not hide an item. `domain/Grocery` parses quantity/unit from titles (`2x Milk`, `Milk x2`, `3 Milk`, `1 kg Rice`, `1.5 l Milk`; units kg/g/l/ml/dozen/pack) into a display title plus quantity label; the Grocery view strips the quantity from the row title and shows the label as a chip in `TodoRowMeta`, and checking off uses the existing complete flow. Quick-add and the editor created in this view auto-apply the `grocery` tag through the `TodoViewModel` view template (an explicit `#grocery` in quick-add text is deduplicated). External apps (such as `:recipes`) can also add merged grocery items directly via `com.vayunmathur.library.intents.todo.AddGroceryItemsContract` (`ACTION_ADD_GROCERY_ITEMS`), validated in `intents/LaunchIntentContract`, routed through `platform/IntentRouter` + `ui/IntentEffect` straight to `TodoView.Grocery`, persisted via `TodoRepository.insertGroceryItems` (tagged `grocery` and placed into an existing grocery-named list when present), and confirmed via snackbar. The view's share action sends the open items as plain text (one per line with quantity, via `Grocery.shareText`) through an `ACTION_SEND` chooser; file export stays in `TodoDataTransfer`. The Grocery view stays phone-only like Habits: `sync/WearTodoSync` does not publish it to the watch, but watch completions of grocery tasks still work through the shared `setDone` paths. Shop handoff: shop exposes only signature-permission assistant intents (`com.vayunmathur.shop.intents.*`, requiring an `IntentLauncher` host todo does not have) and a `shop://cart` deep link that opens the cart with no search query, so there is no clean per-item "find in Shop" intent callable from todo without a module dependency — no `:shop` dependency is taken and no per-item shop action is offered.
- `exportSchema = true`: bump the DB version and commit `schemas/…/<n>.json` with every schema change; extend `TodoMigrationTest`.
- `settings.gradle.kts` lists `:todo` twice — harmless Gradle quirk.

## Key files
### Root
- MainActivity.kt (intent capture → `platform/IntentRouter`), Navigation.kt, Route.kt, TodoApplication.kt
### data/
- Todo.kt, TodoList.kt, HabitLog.kt (local-only habit history), TodoDatabase.kt (DAOs), TodoMigrations.kt, TodoRepository.kt, TodoSettings.kt (DataStore)
### domain/
- TodoQuery.kt, TodoView.kt, QuickAddParser.kt + QuickAddWords.kt, Recurrence.kt, Completion.kt, Habits.kt, HabitHeatmap.kt, Grocery.kt, DueDates.kt, DueBuckets.kt, Positions.kt, Reminders.kt, format/
### platform/
- TodoViewModel.kt, TodoEditor.kt, TodoListUiContract.kt, TodoEditorUiContract.kt, TodoBackground.kt, IntentRouter.kt, TodoDataTransfer.kt, AppBackupAgent.kt
### ui/
- NavigationEntries.kt, TodoLoadingScreen.kt, TodoShell.kt, TodoDetailPlaceholder.kt, TodoListPage.kt, TodoListScreen.kt, TodoDetailPage.kt, TodoDetailScreen.kt, HabitHeatmapCard.kt, SettingsPage.kt, SettingsScreen.kt, IntentEffect.kt
### ui/dialogs/
- ListPickerDialog.kt, ListSectionPickerDialog.kt, ListEditDialog.kt, TodoDatePickerDialog.kt, TodoTimePickerDialog.kt, DeleteTodoDialog.kt, DeleteListDialog.kt, ImportConfirmDialog.kt (stateless dialog content for the dialog routes)
### sync/
- RelayTodoProvider.kt, RelayEnvelopes.kt, CalendarMirror.kt, WearTodoSync.kt (phone conduit client node; catalog/page publish, watch-state receive, page/sync requests and watch-op application; wire protocol `com.vayunmathur.library.wearlink.todo.WearTodoProtocol` in `:library:wearlink`), WearLinkBridge.kt (watch conduit client node; catalog/page receive into the store, watch-state publish, pending-op flush, page/sync requests)
### Watch experience (ui/ + data/)
- ui/WearMainActivity.kt — watch entry (WearShellActivity)
- ui/WearRoute.kt, WearTodoHomeScreen.kt, WearTodoPageScreen.kt, WearTodoTaskScreen.kt, WearTodoQuickAddScreen.kt, WearTodoEditScreen.kt, WearTodoConfirmDeleteScreen.kt
- data/WearTodoStore.kt — watch cache (catalog, pages, pending ops)
- platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
### notifications/ widget/ service/ intents/
- ReminderScheduler, ReminderReceiver, ReminderActionReceiver, BootReceiver, DigestScheduler; TodayWidget, QuickAddWidget; QuickAddTileService; LaunchIntentContract (MainActivity/OpenOnPhoneReceiver intent validation), Get/Insert/CompleteTodoIntent (openassistant tools)

## Verify (this module only)
```
./gradlew :todo:compileDevKotlin :todo:testDevUnitTest :todo:lint
./gradlew checkMetadata
./gradlew :todo:metadata   # regenerate listing screenshots after UI changes
```
Relay changes: also `./gradlew :everysync:testDevUnitTest`.
- Wear Tile: `service/TodoTileService` (a `MaTileService` in `:library:weartiles`) renders the default view's open count and top open task from `WearTodoStore`; the store requests a tile update on catalog/page changes, plus 15-minute freshness. Tap opens `WearMainActivity`.
