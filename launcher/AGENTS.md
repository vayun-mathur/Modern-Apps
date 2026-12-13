# AGENTS.md — launcher/ (':launcher')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `launcher/` + allowed shared modules. Do not root-scan.

_Install: ./install launcher (dev by default). For a TV over Wi-Fi: `sh launcher/install-tv.sh <TV_IP>` builds, installs and offers to set it as the default home; `sh launcher/undo-tv.sh <TV_IP>` restores the stock home._
- Gradle: :launcher / dir: launcher/
- Package roots present: ui, data, domain, platform, notifications, sync
- Entry files: MainActivity.kt (sole launcher entry; routes watches to WearMainActivity, then UiMode-routed), Route.kt + Navigation.kt (phone), ui/TvRoute.kt + ui/TvNavigation.kt (TV), ui/WearMainActivity.kt (watch)
- Deps: :library:room + :library:wearlink + :library:log + :library:xr + Wear Compose (material + foundation) + androidx.tv.material (via common-conventions-tv)
- Metadata: metadata_data/launcher.md (present, mentions TV mode)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline home-screen replacement — paged grid, hotseat, folders, searchable drawer, real widget hosting on phones; calm banner home with HDMI inputs and D-pad reorder on TVs; launcher-style app drawer on watches. One APK routes by form factor and UI mode. Layout in encrypted Room (phone) / DataStore order (TV) / JSON store (watch); no account, nothing uploaded.
**Key features:**
- Workspace grid with drag/drop/reorder/folder-merge, drop-bar targets, page-edge dwell, widget resize frames (`ui/components/` drag system + `domain/` placement math)
- App drawer with fast scroll + predictions; widget host incl. configurable providers (`platform/LauncherWidgetHost`)
- Icon cache, app-change monitor, privilege-gated surfaces; settings pages
- TV mode: art-forward home inside overscan padding — minimal header (date left, clock + focusable Wi-Fi chip right, top scrim over a dark gradient), unlabeled rows on one six-column grid (every app as 16:9 banners, six per row, vertically scrolling past two rows; HDMI chips, only when inputs exist; utility tiles App Store/Add app/Reorder/Settings/Make-default-home), captions under banners always on, leanback focus halo (1.06 scale + white-over-dark keyline; held tile 1.08 + primary keyline + MOVING badge), column-preserving no-wrap D-pad travel with focus restored to the last app, hold-OK/MENU edit menu plus single-OK pick-up/drop reorder with focus-chase and slot glide, no in-app settings and no title or hint text — the Settings tile opens the TV's system settings (`platform/TvSystemSettings`: Google TV `com.android.tv.settings/.MainSettings`, else `Settings.ACTION_SETTINGS`; tile disabled when neither resolves), HOME role — DataStore order + focus prefs, no Room/widget init
- TV tile art loads activity banner (`PackageManager.getActivityBanner`) first, then application banner, then the app icon (`platform/TvApps.banner`); the tile image fills the whole 16:9 card. Every MA leanback app declares `android:banner` on both its `<application>` and its leanback activity with a Modern-Apps family banner PNG (shared #17191F background, per-app accent chip with its launcher-icon symbol, white app-name wordmark), so MA tiles show full-bleed brand art rather than a cropped phone icon. `platform/TvArtCache` keys art by package + installed (versionCode, lastUpdateTime) and `TvHomeViewModel` drops the changed package on package broadcasts (incl. `PACKAGE_REPLACED`), so an update install shows its new art without a launcher restart. On cold start `TvHomeViewModel.refreshApps` fetches DataStore settings, installed apps, HDMI inputs, and system-settings availability in parallel on `Dispatchers.IO`, publishes the tile grid immediately with cached or placeholder art (flipping `hasLoaded`), and decodes missing banners/icons progressively in the background while respecting focus and `movingKey`.
**Architecture / data-flow:** `ui/` home/drawer/folder/settings → `platform/LauncherViewModel` (+ `LauncherUiContract`) → `data/LauncherRepository` over Room; `platform/LauncherLifecycleOps` hydrates all 10 phone preferences from a single `DataStoreUtils.snapshot()` read while preserving `mutatedPrefKeys` and `iconScale` bounds; `domain/` is pure grid math (occupancy, placement, reorder, folders, hotseat, pagination) — the single biggest pure-logic area in any app, testable without Compose. `ui/Tv*` → `platform/TvHomeViewModel` (+ `TvUiContract`) → `data/TvPrefs` (DataStore); `domain/TvRowOrder` is pure row-order math and `domain/TvFocusGrid` is pure D-pad focus/restore math. `MainActivity` routes by `UiModeManager`; neither mode initializes the other's stack.
**Entry points + reading order:** `Route` (`Loading`/`Home`/`Settings`/`UninstallDialog`) → `MainActivity.kt` (UiMode branch) → phone `Navigation.kt` (`rememberLoadingNavBackStack` on `LauncherViewModel.hasLoaded` → `ui/LauncherLoadingScreen.kt` with `containerColor = Color.Transparent` over the wallpaper) → `ui/HomeWorkspace.kt` → `platform/LauncherViewModel.kt` → `domain/GridPlacer.kt` + `domain/ReconcileUseCase.kt`; TV `TvRoute` (`Loading`/`Home`) → `ui/TvNavigation.kt` (`rememberLoadingNavBackStack` on `TvHomeViewModel.hasLoaded` → `ui/TvLauncherLoadingScreen.kt`) → `ui/TvHomeScreen.kt` → `platform/TvHomeViewModel.kt` → `domain/TvRowOrder.kt` + `domain/TvFocusGrid.kt`.

## One APK, three form factors (phone + TV + watch)
This module is the single Launcher APK for phones, TVs and watches: same
`applicationId = "com.vayunmathur.launcher"` and signing on all, as the
WearLink handshake requires. The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones/TVs; required=false is disallowed for this feature), plus
touchscreen not-required and
`com.google.android.wearable.standalone=false`; distribution is
sideload/F-Droid, not Play's watch channel, so the APK installs on
phones, TVs and watches alike. `platform/FormFactor.kt`
reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the
sole launcher entry) forwards watches to `ui/WearMainActivity` before
any phone/TV state loads; phones/TVs get the UiMode-routed UI. There are two broadcast receivers:
the conduit sync-trigger receiver
(`sync/ConduitSyncTriggerReceiver`) starts the phone sync
(`sync/WearLauncherSync`) outside the phone path, and the open-on-phone
receiver (`sync/OpenOnPhoneReceiver`) launches the main activity; the watch
bridge (`sync/WearLinkBridge`) starts only from `ui/WearMainActivity`, so
neither runs on the wrong form factor.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps only the phone branch's `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the launcher UI renders in a spatial panel; everywhere else it renders directly, unchanged. The watch routing in `MainActivity.onCreate` and the TV (`tvMode`) branch run before and beside this and are untouched. On XR there is no third-party HOME election (same boundary as watch) — the XR version is the phone launcher UI as a spatial panel, not a headset home screen.

## Watch experience (in this module)
- `ui/WearMainActivity` (`exported=false`, no launcher/HOME filter
  of its own) opens on the watch-face home (`ui/WearWatchFaceScreen`,
  `WearRoute.Home`): our clock over the selected face's declared
  preview art when `platform/WearWatchFaceReader` can identify that
  face from a system hint (no public API names the selection, and a
  third party cannot host the live system face — previews are read
  from installed watch-face services' public meta-data, unidentified
  faces fall back to the plain clock, never a guess), following
  hint/package changes live. Swipe up (or tap) opens the single watch
  drawer surface — stock has one drawer (sysui
  AllAppsLauncherActivity), swipe-right/back dismisses it — rendering
  installed apps with long-press app-info. The watch drawer replicates the stock Pixel Watch
  global launcher in `domain/WearLauncherSpec` (3-column grid,
  circular icon cells at the stock 48/52/54/58dp smallest-width
  buckets, 6dp margins, no text labels, "Apps" header with 12dp
  bottom margin, column top padding 13% of screen height,
  ScalingLazyColumn crown scrolling with scaling/edge fade, focus
  requested on entry so the crown scrolls immediately, button press
  indication, and a per-icon extracted-colour cell background
  derived from the icon's opaque pixels); there is no settings row
  or screen — the system Settings app is an ordinary alphabetical
  grid cell, as in stock; the Flashlight grid cell sits at its
  alphabetical stock slot and launches `ui/WearFlashlightActivity`
  by explicit component intent in this APK (our own screen torch:
  max brightness, double-tap white/red, camera torch only when
  `FEATURE_CAMERA_FLASH` exists); the stock Google flashlight
  package is hidden in our drawer. Analysis:
  `analysis/wear-launcher-divergences.md` (gitignored).
- App view (grid/list): `ui/WearRoute` routes Drawer ↔ AppView from
  `WearMainActivity` (back pops to the drawer). The drawer follows
  stock's `wear_launcher_ui_mode` global read-only until the user picks
  a mode on the AppView route (tap/long-press the "Apps" header; stock's
  user picks in the system Settings app, and the drawer keeps no
  settings row). The override + themed-icons toggle persist in
  `data/WearLauncherStore` (`wear-launcher-prefs.json`). List mode is
  chip rows at stock 36dp icon / 2dp separator / 16dp side padding.
  Installing apps render as promise cells (stock alpha 0.54, 28dp inner)
  fed by `platform/WearPackageMonitor` (`LauncherApps` loading-progress
  callbacks + live reload on package changes). Themed icons (AppView
  toggle, default off as stock's sysui flag) render adaptive icons'
  monochrome layer or a saturation-0 transform in `ui/WearIcon`. In
  ambient (`AmbientModeSupport` on `WearMainActivity`) the drawer dims
  and shifts per ambient tick; low-bit/burn-in sysui extras stay
  system-only.
- HOME on watch: `MainActivity`'s single filter already carries
  `HOME + DEFAULT`, so this APK is HOME-resolvable on a watch and
  forwards to `WearMainActivity`. On stock Wear OS there is still
  no third-party HOME election: sysui (`SysUiActivity`,
  `MAIN+HOME+HOME_MAIN`) is the privileged default and `ROLE_HOME`
  holder, with no user picker or grant for third parties, so the
  watch experience is selectable only where the OS offers a default-
  home choice (it cannot be forced by code) and never claims the
  watch-face home, QS/notifications shades or tiles, which stay
  system. Phone/TV HOME in `MainActivity` is unchanged.
- Watch state persists in `data/WearLauncherStore`
  (`wear-launcher-favorites.json` / `wear-launcher-recents.json` /
  `wear-launcher-prefs.json`, hydrated in parallel on `Dispatchers.IO`
  with per-file locks before `hasLoaded` flips true); installed apps are
  enumerated by `platform/InstalledApps`, sections are pure in
  `domain/WearLauncherModel`.
- Watch listing screenshots are the `group = "wear"` previews in
  `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by
  `:launcher:metadata` into `metadata_data/photos/launcher/wear/`;
  phone shots use the `phone` bucket.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.launcher.WearLauncherProtocol`; the golden-JSON tests in this module pin the shared code's wire format.
- Favorites + watch-state sync: conduit data items (`/launcher/favorites`, `/launcher/watch-state`)
- Sync request: conduit message (`/launcher/request-sync`), watch -> phone only
- Only the phone hotseat (pinned row) syncs — not the workspace grid, folders or widgets. Recents are watch-local and never sync.
- **Transport: Watch conduit client** — phone side `sync/WearLauncherSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `launcher`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; favorites republish on conduit `Connected`.
- **Push triggers:** the publish also runs on the phone Watch app's scheduled sync-trigger intent (`sync/ConduitSyncTriggerReceiver`, exported only under the `CONDUIT` signature permission, ignored on watches, awaiting `WearLauncherSync.awaitBoundAndPublish()` inside `goAsync()` — no UI, no prompt) and debounced on phone hotseat mutations. Data arriving while the receiving process is dead lands in the conduit host's persistent store and replays on registration.
- **Open on phone:** the watch request (`/launcher/open-on-phone` conduit message, sent from `ui/WearAppViewScreen` via `sync/WearLinkBridge.openOnPhone`) is handled live by the sync message listener when this app is registered, and otherwise the phone conduit host broadcasts `OpenOnPhoneContract.ACTION` (package-addressed, `CONDUIT` signature permission) to `sync/OpenOnPhoneReceiver`, which launches the main activity as a new task — no phone process needs to be running first.

**Gotchas:**
- Exempt from the raw-animation rule: built on `animateBounds`/`Animatable` — do NOT "migrate" its motion to library helpers. TV code under `tv/` keeps using `library.ui` helpers anyway — no regression just because the package is exempt.
- Reconcile (installed-apps vs stored layout) runs on package changes — launcher bugs after installs live in `ReconcileUseCase` + `LauncherAppsMonitor`
- Drag input math is in `domain/`, gesture plumbing in `ui/components/` — keep them separated
- TV Back order: edit menu → cancel hold (quiet restore) → disarm reorder → no-op. TV focus: Left/Right never wrap inside the app banners, Up/Down keep the column (`TvFocusGrid`), edges fall through to the header/inputs/utility rows on the same six-column grid, and focus restores to `TvPrefs.lastFocusedPackage`; never add a focusable outside the overscan padding (`TvHomeDesign`).
- Privileged boundary: Recents/Overview/taskbar need priv-app signature + START_TASKS_FROM_RECENTS/MOVE_TO_FOREGROUND-class APIs + IOverviewProxy; ROLE_HOME alone cannot draw them. `LauncherPrivilege.overviewProxyAvailable()` is the inert hook documenting that boundary (see LauncherPrivilege.kt).
- One HOME filter carries MAIN+LAUNCHER+LEANBACK_LAUNCHER+HOME+DEFAULT together — split filters on one activity confuse resolver elections.

## Key files
### Root — entry + navigation
- com/vayunmathur/launcher/MainActivity.kt
- com/vayunmathur/launcher/Navigation.kt
- com/vayunmathur/launcher/Route.kt
### data/ — encrypted layout store
- com/vayunmathur/launcher/data/LauncherDatabase.kt
- com/vayunmathur/launcher/data/LauncherRepository.kt
- com/vayunmathur/launcher/data/LauncherItemEntity.kt
### domain/ — pure grid math (no Android/Compose)
- com/vayunmathur/launcher/domain/ReconcileUseCase.kt
- com/vayunmathur/launcher/domain/GridPlacer.kt
- com/vayunmathur/launcher/domain/GridReorder.kt
- com/vayunmathur/launcher/domain/CellOccupancy.kt
- com/vayunmathur/launcher/domain/CellRect.kt
- com/vayunmathur/launcher/domain/ContainerRef.kt
- com/vayunmathur/launcher/domain/AutoPlacer.kt
- com/vayunmathur/launcher/domain/DropBarTargets.kt
- com/vayunmathur/launcher/domain/FolderMerge.kt
- com/vayunmathur/launcher/domain/FolderRules.kt
- com/vayunmathur/launcher/domain/GridPreview.kt
- com/vayunmathur/launcher/domain/HotseatArrange.kt
- com/vayunmathur/launcher/domain/LauncherItemType.kt
- com/vayunmathur/launcher/domain/LauncherTuning.kt
- com/vayunmathur/launcher/domain/Launcher3Geometry.kt — GrapheneOS Launcher3 phone geometry (icon/label sizes by column count, edge margin, cell gutter, indicator/drop-target/folder/all-apps/widget-picker/popup/shortcut/badge dimens, paddings buckets) plus wide-screen/tablet adaptive all-apps columns (`adaptiveAllAppsColumns`) and centered max-width caps (`TabletWorkspaceMaxWidthDp`, `TabletHotseatMaxWidthDp`, `TabletDropBarMaxWidthDp`, `FolderMaxWidthDp`) that are no-ops on compact phones; phone UI reads sizes from here, evidence in `analysis/launcher3-ui-gap.md` and remaining-gap audit in `analysis/launcher3-divergences.md` (both gitignored). Workspace labels render white with a double (ambient+key) shadow on the wallpaper; drawer/folder-sheet labels use the surface colour
- com/vayunmathur/launcher/domain/PageCount.kt
- com/vayunmathur/launcher/domain/ReorderDwell.kt
- com/vayunmathur/launcher/domain/FastScroll.kt
- com/vayunmathur/launcher/domain/WidgetResize.kt
- com/vayunmathur/launcher/domain/NewApps.kt
- com/vayunmathur/launcher/domain/NotificationDots.kt — notification-dot decision (enabled + granted + active); dot is 10dp, 24dp is the work-profile badge
- com/vayunmathur/launcher/notifications/LauncherNotificationListener.kt — NotificationListenerService (manifest, BIND_NOTIFICATION_LISTENER_SERVICE); dots only after user grants notification access via Home Settings → ACTION_NOTIFICATION_LISTENER_SETTINGS
- Themed icons: renderer-level opt-in (Settings, default off; Graphene pref screen has no toggle) using API 33+ monochrome adaptive layer in LauncherHomeOps/ThemedIconDrawable
### platform/ — ViewModel, monitor, widgets, bridge
- com/vayunmathur/launcher/platform/LauncherViewModel.kt
- com/vayunmathur/launcher/platform/LauncherUiContract.kt
- com/vayunmathur/launcher/platform/LauncherAppsMonitor.kt
- com/vayunmathur/launcher/platform/LauncherPredictions.kt
- com/vayunmathur/launcher/platform/LauncherWidgetHost.kt
- com/vayunmathur/launcher/platform/LauncherWidgets.kt
- com/vayunmathur/launcher/platform/IconCache.kt
- com/vayunmathur/launcher/platform/ActivityBridge.kt
- com/vayunmathur/launcher/platform/LauncherPrivilege.kt
- com/vayunmathur/launcher/platform/AppBackupAgent.kt — platform backup: SQLCipher DB via `SqlCipherDbCodec` plaintext round-trip (raw DB + `secure_prefs` excluded in `res/xml/data_extraction_rules.xml`); payload also carries `datastore_default`, `tvlauncher_config` and the watch JSON files
- com/vayunmathur/launcher/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
- com/vayunmathur/launcher/platform/InstalledApps.kt — watch installed-app enumeration + settings targets
### Watch experience (ui/ + data/ + domain/ + platform/ + sync/)
- com/vayunmathur/launcher/ui/WearMainActivity.kt — watch entry (exported=false); starts on `WearRoute.Loading` (`WearLauncherLoadingScreen`) via `rememberLoadingNavBackStack` until `WearLauncherStore.hasLoaded` flips true
- com/vayunmathur/launcher/ui/WearWatchFaceScreen.kt (watch-face home) + WearLauncherLoadingScreen.kt (startup loading surface) + WearLauncherScreen.kt (the single drawer surface; gates `wear_no_apps` empty copy on store + installed-app load completion) + WearListRows.kt (list/promise rows) + WearIcon.kt (icon pipeline, mono transform) + WearRoute.kt (Loading/Home/Drawer/AppView) + WearAppViewScreen.kt (App view settings)
- com/vayunmathur/launcher/platform/WearWatchFaceReader.kt — installed watch-face enumeration + selected-face hint matching + preview decoding; com/vayunmathur/launcher/domain/WearWatchFace.kt — pure face model/selection/clock formatting
- com/vayunmathur/launcher/platform/WearPackageMonitor.kt — LauncherApps promise/change monitor + stock App-view global reader
- com/vayunmathur/launcher/ui/WearFlashlightActivity.kt + WearFlashlightScreen.kt — our own watch flashlight (drawer hardcoded cell target)
- com/vayunmathur/launcher/data/WearLauncherStore.kt
- com/vayunmathur/launcher/domain/WearLauncherModel.kt + WearLauncherSpec.kt (stock drawer geometry/cells) + WearFlashlight.kt (flashlight modes)
- com/vayunmathur/launcher/sync/WearLauncherSync.kt — phone conduit client node; favorites publish, watch-state receive, request-sync handling
- com/vayunmathur/launcher/sync/WearLinkBridge.kt — watch conduit client node; favorites receive into the store, watch-state publish

### TV mode (UiMode-routed, DataStore order, no Room/widgets)
- com/vayunmathur/launcher/ui/TvRoute.kt — Loading + Home routes; no in-app settings
- com/vayunmathur/launcher/ui/TvNavigation.kt
- com/vayunmathur/launcher/ui/TvLauncherLoadingScreen.kt — stateless `TvRoute.Loading` surface over the dark TV gradient with header, disabled utility row, and scaffold refresh indicator
- com/vayunmathur/launcher/ui/TvHomeDesign.kt — overscan/type/motion tokens for the 10-foot UI
- com/vayunmathur/launcher/data/TvPrefs.kt — order and last-focused package
- com/vayunmathur/launcher/domain/TvRowOrder.kt
- com/vayunmathur/launcher/domain/TvFocusGrid.kt — column-preserving no-wrap focus + restore math
- com/vayunmathur/launcher/domain/BoundedCache.kt — pure thread-safe LRU memo (backing for the TV raster cache in `ui/components/RememberRaster.kt`)
- com/vayunmathur/launcher/platform/TvHomeViewModel.kt
- com/vayunmathur/launcher/platform/TvUiContract.kt
- com/vayunmathur/launcher/platform/TvApps.kt
- com/vayunmathur/launcher/platform/TvInputs.kt
- com/vayunmathur/launcher/platform/TvHomeRole.kt
- com/vayunmathur/launcher/platform/TvSystemSettings.kt — system-settings intent resolution (Google TV component, else generic action)
- com/vayunmathur/launcher/platform/TvArtCache.kt
- com/vayunmathur/launcher/ui/TvHomeScreen.kt
- com/vayunmathur/launcher/ui/TvHomePage.kt
- com/vayunmathur/launcher/ui/TvClockHeader.kt
- com/vayunmathur/launcher/ui/TvAppGrid.kt
- com/vayunmathur/launcher/ui/TvInputsRow.kt
- com/vayunmathur/launcher/ui/TvActionsRow.kt
- com/vayunmathur/launcher/ui/TvEditMenu.kt
- com/vayunmathur/launcher/ui/components/TvBannerTile.kt
- TV listing screenshots are the `group = "tv"` previews in `src/screenshotTest/.../ui/TvMetadataPreviews.kt`, collected by `:launcher:metadata` into `metadata_data/photos/launcher/tv/`

### ui/ + ui/components/ — workspace, drawer, drag system
- com/vayunmathur/launcher/ui/LauncherLoadingScreen.kt — stateless `Route.Loading` surface keeping `containerColor = Color.Transparent` over the live wallpaper with scaffold refresh indication
- com/vayunmathur/launcher/ui/HomeWorkspace.kt
- com/vayunmathur/launcher/ui/HomePage.kt
- com/vayunmathur/launcher/ui/HomeContent.kt
- com/vayunmathur/launcher/ui/WorkspacePage.kt
- com/vayunmathur/launcher/ui/WorkspaceGrid.kt
- com/vayunmathur/launcher/ui/HomeGestureRoot.kt
- com/vayunmathur/launcher/ui/HomeDropLogic.kt
- com/vayunmathur/launcher/ui/HomeLaunch.kt
- com/vayunmathur/launcher/ui/HomeEffects.kt
- com/vayunmathur/launcher/ui/HomeOverlays.kt
- com/vayunmathur/launcher/ui/HomePopups.kt
- com/vayunmathur/launcher/ui/HomeConstants.kt
- com/vayunmathur/launcher/ui/HomeDrawerSwipe.kt
- com/vayunmathur/launcher/ui/WorkspaceOptionsContent.kt
- com/vayunmathur/launcher/ui/HotseatBar.kt
- com/vayunmathur/launcher/ui/FolderContent.kt
- com/vayunmathur/launcher/ui/DrawerContent.kt
- com/vayunmathur/launcher/ui/DrawerCells.kt
- com/vayunmathur/launcher/ui/DrawerFastScroll.kt
- com/vayunmathur/launcher/ui/ItemMenuContent.kt
- com/vayunmathur/launcher/ui/dialogs/UninstallDialogContent.kt (stateless content of the `Route.UninstallDialog` destination)
- com/vayunmathur/launcher/ui/SettingsPage.kt
- com/vayunmathur/launcher/ui/SettingsContent.kt
- com/vayunmathur/launcher/ui/WidgetPickerContent.kt
- com/vayunmathur/launcher/ui/components/LauncherDragController.kt
- com/vayunmathur/launcher/ui/components/DragLayer.kt
- com/vayunmathur/launcher/ui/components/DragFeedback.kt
- com/vayunmathur/launcher/ui/components/DragSourceModifier.kt
- com/vayunmathur/launcher/ui/components/DropTargetModifier.kt
- com/vayunmathur/launcher/ui/components/DropBar.kt
- com/vayunmathur/launcher/ui/components/CellLayout.kt
- com/vayunmathur/launcher/ui/components/CellPlacement.kt
- com/vayunmathur/launcher/ui/components/LauncherDragInput.kt
- com/vayunmathur/launcher/ui/components/LauncherDragInputSection.kt
- com/vayunmathur/launcher/ui/components/LauncherAppIcon.kt
- com/vayunmathur/launcher/ui/components/LauncherItemIcon.kt
- com/vayunmathur/launcher/ui/components/PopupRow.kt — stock popup row (52dp, 10/14dp padding), not shared SettingsRow
- com/vayunmathur/launcher/ui/components/StockSearchPill.kt — stock 48dp/12dp drawer+widget-picker search pill, not shared M3 field
- com/vayunmathur/launcher/ui/components/LauncherPopup.kt
- com/vayunmathur/launcher/ui/components/LauncherPopupSurface.kt
- com/vayunmathur/launcher/ui/components/MergeRing.kt
- com/vayunmathur/launcher/ui/components/ReorderPreview.kt
- com/vayunmathur/launcher/ui/components/PageIndicator.kt
- com/vayunmathur/launcher/ui/components/PageEdgeDwell.kt
- com/vayunmathur/launcher/ui/components/FastScrollStrip.kt
- com/vayunmathur/launcher/ui/components/HostedWidget.kt
- com/vayunmathur/launcher/ui/components/MissingWidget.kt
- com/vayunmathur/launcher/ui/components/WidgetResizeFrame.kt
- com/vayunmathur/launcher/ui/components/AppWindowBounds.kt

## Verify (this module only)
```
./gradlew :launcher:compileDevKotlin
./gradlew :launcher:lint
./gradlew :launcher:checkMetadata
```
