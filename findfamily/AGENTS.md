# AGENTS.md — findfamily/ (':findfamily')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `findfamily/` + allowed shared modules. Do not root-scan.

_Install: ./install findfamily (dev by default)._
- Gradle: :findfamily / dir: findfamily/
- Package roots present: ui, data, domain, platform, network, notifications, intents, service, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity) + Route.kt + Navigation.kt + ui/WearMainActivity.kt
- Deps: :library:findfamily-core (shared KMP brain, see `docs/specs/findfamily-spec.md`), :library:network, :library:e2ee-p2p, :library:room, :library:work, :library:image, :library:map, :library:aosp-stubs, :library:wearlink, :library:xr, Wear Compose (material + foundation)
- Metadata: metadata_data/findfamily.md (present)
- Rust: no / screenshotTest: yes

### Relay server (backend, outside this repo)
WebSocket relay host: `wss://api.maproj.org/api/ws` (Cloudflare FIRST_PARTY pins). Server checkout: `../location_share_server` (sibling of this repo root, `C:\Users\Vayun\Documents\code\location_share_server`). Live SSH: `ssh root@87.86.80.39`. Full details: root `AGENTS.md` → "Backend server (outside this repo)".

## Overview
**Purpose:** End-to-end encrypted location sharing for family and friends — no emails, phone numbers, or personal info required. Requires internet.
**Key features:**
- `findfamily://add/<base26>?k=<fingerprint>` invites (fingerprint verified fail-closed on connect, verified bundle pinned; legacy links without `k=` still parse — see `docs/specs/findfamily-spec.md`), temporary links, a Security Code dialog and a delete-person action on the person sheet; no per-person hide/sharing toggle and no overflow menu icon (pause sharing via the Quick Settings tile)
- Saved places (waypoints) with enter/leave notifications plus no-show alerts driven by `domain/NoShowPolicy`
- Live battery, speed, and dwell-time per person; UWB precision ranging where hardware supports it
- Powered-off finding (BLE beacons) and a Quick Settings tile to stop sharing instantly
**Architecture / data-flow:** Single `MainPage` UI + `platform/FindFamilyViewModel` over `data/FindFamilyRepository` (Room: users, waypoints, links, no-show alerts); live location flows through `platform/LocationTracking*` foreground service + BLE tracker protocol (`domain/Tracker*`, `platform/Tracker*`) and UWB ranging (`domain/Uwb*`, `platform/Uwb*`), relayed E2EE via `:library:e2ee-p2p` (`network/Networking*`). `onCreateBeforeContent`: validate deep-link/notification intents via `intents/MainActivityIntentContract`, then `NetworkClient.init(FIRST_PARTY)`.
**Entry points + reading order:** `Route` (`Loading` / `MainPage` / `PersonSheet` / `WatchSheet` / `WaypointSheet` / `PersonHistory` / `FirstRunSheet` / `AddPersonDialog` / `AddLinkDialog` / `AddTrackerDialog` / `MissingFeaturesDialog` / `NoShowAlertDialog` / `PermissionUpgradeDialog` / `SecurityCodeDialog` / `UwbRangingPage` / `DeviceFindWatch`) → `Navigation.kt` → `ui/MainPage.kt` → `platform/FindFamilyViewModel.kt` → `data/FindFamilyRepository.kt`. Dialogs are routes: screens push `Route.…Dialog` and the entry renders the stateless `…Content` under `ui/dialogs/` unconditionally (all `DialogPage()`); `PersonDetailSheet` only requests the no-show dialog via its `onShowNoShowAlert` callback. Startup loading and person/watch/waypoint/first-run selection are route-driven overlay panels, not dialogs: `Navigation` uses `rememberOverlayLoadingNavBackStack(host = Route.MainPage, loading = Route.Loading, ready = hasLoaded)` gated on `FindFamilyViewModel.hasLoaded` (flipped on the first Room users emission, even when empty) so the live map mounts immediately while `Loading` renders `ui/FindFamilyLoadingSheet` (`SheetLoadingContent`) in the bottom panel until initial data arrives, and `FirstRunSheet` / `noShowTarget` wait for `hasLoaded` before pushing. `Loading` / `PersonSheet` / `WatchSheet` / `WaypointSheet` / `FirstRunSheet` are `OverlayPage()` routes whose entries render only their panel content, delivered by the navigation layer into the one persistent `MainPage` host's bottom panel (phone sheet in the repo's `FreeHeightBottomSheetScaffold`, expanded side panel), so the host — map and its single sheet state — is composed exactly once and the map stays reachable to move a saved place by dragging it; back pops the overlay and returns the panel to the family list. History is not a panel mode: `Route.PersonHistory` is a separate full screen with its own map and the history scrubber, pushed by the map's history FAB and popped by back to the live map page. Every route has a deterministic capture in `src/screenshotTest` (`MetadataPreviews`, `<n>-<route-kebab>`).
**Gotchas:**
- Location permission spec must request fine AND coarse together (Android 12+ Precise/Approximate choice; fine alone is ignored), plus background location and `BLUETOOTH_SCAN` — the powered-off-finder scanner starts then dies without it
- `singleTop` warm-start invites/UWB taps arrive via `onNewIntent`, not a fresh `onCreate`
- `AddTrackerDialog` is dev-only (`DEV_BUILD` custom UWB tracker binding); don't expose it in release flows
- Upgrades from app versions before v2.6.0 start fresh: the `FFDatabase` floor is DB v5, pre-floor DB v1–v4 opens destructively (no data carried over), and DB v5 onward migrates normally

## One APK, two form factors (phone + watch)
This module is the single FindFamily APK for phones and watches: same
`applicationId = "com.vayunmathur.findfamily"` and signing on both, as
the WearLink handshake requires. The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), plus
touchscreen not-required and
`com.google.android.wearable.standalone=false`; distribution is
sideload/F-Droid, not Play's watch channel, so the APK installs on
phones and watches alike. `platform/FormFactor.kt` reads
`PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the sole launcher entry) forwards watches to `ui/WearMainActivity` before any
phone state loads; phones get the map UI. `platform/BootReceiver` gates on the same signal: on
phones it restarts location sharing and no-show checks, while on watches it never starts phone
location sharing and instead re-enqueues `sync/WatchLocationWorker` for background watch location
sync.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the whole phone root (`OfflineAware`, the permission gate and the `Navigation` host with its persistent map host) in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the map and overlay sheet render in a spatial panel; everywhere else they render directly, unchanged. The watch routing in `MainActivity.onCreate` runs before any of this, so the watch experience is untouched. A 3D map in space is a follow-up; the headset experience is the panel only.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol`; the golden-JSON tests in this module pin the shared code's wire format. The phone stays the only E2EE endpoint: peer reports are decrypted into Room by the existing pipeline, and only the already-decrypted all-people summaries cross the conduit.
- Snapshot + watch-state sync: conduit data items (`/findfamily/snapshot` phone -> watch, `/findfamily/watch-state` watch -> phone)
- Ops + sync request: conduit messages (`/findfamily/op` stop-sharing / request-refresh, `/findfamily/request-sync`), watch -> phone only
- **Transport: Watch conduit client** — phone side `sync/WearFindFamilySync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `findfamily`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; snapshots republish on conduit `Connected` and on Room changes. `FormFactor` picks the side at runtime, so only one of the two nodes runs on a given device.
- **Push triggers:** the publish also runs on the phone Watch app's scheduled sync-trigger intent (`sync/ConduitSyncTriggerReceiver`, exported only under the `CONDUIT` signature permission, invoking `WearFindFamilySync.triggerPush()` — no UI, no prompt). Data arriving while the receiving process is dead lands in the conduit host's persistent store and replays on registration.
- **Open on phone:** the watch request (`/<appId>/open-on-phone` conduit message; camera: `OPEN_ON_PHONE` op) is handled live by the sync message listener when this app is registered, and otherwise the phone conduit host broadcasts `OpenOnPhoneContract.ACTION` (package-addressed, `CONDUIT` signature permission) to `sync/OpenOnPhoneReceiver`, which launches the main activity as a new task — no phone process needs to be running first.

## Watch experience (in this module)
- `ui/WearMainActivity` (a `WearShellActivity`, `exported=false`, no
  launcher filter) gates upfront via `WearPermissionsGate` on foreground
  location (`ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION`),
  background location (`ACCESS_BACKGROUND_LOCATION`), nearby UWB
  `RANGING` when supported by hardware/SDK, and `POST_NOTIFICATIONS`
  (API 33+), then routes `ui/WearRoute` over people home (every
  person, most-recent first) / per-person detail (precise fix
  age/accuracy/place + relative view) / the all-people relative map
  centred on the phone-supplied region. There is no vector basemap:
  markers plot relative to the centre, stale fixes are labelled by
  age, and precision is never faked.
- Watch state persists in `data/WearFindFamilyStore`
  (`wear-findfamily-snapshot.json`); presentation helpers live in
  `domain/WearRelative.kt`; the watch sync side is
  `sync/WearLinkBridge.kt`.
- Own-device companion features (device surfaces only, never member/person
  surfaces): the paired watch is presented on the phone as "Your watch"
  using the same card and circular map-pin styling as people (`ui/WatchPicture`,
  `ui/WatchDeviceCard`, showing travelling speed and `BatteryBar` icon),
  tapping either the card or the map pin opens its overlay detail route
  `Route.WatchSheet` (`ui/WatchSheet` / `ui/WatchDetailSheet`) where Find
  and Ring actions live. Fed by the watch's conduit fix at
  `/findfamily/watch-location` (`sync/WatchLocationPublisher`, cadence in
  `domain/WatchLocationCadence`: first fix, then 5 min / 100 m / 15 min,
  with `speedMps` and battery) running in the background even when FindFamily
  is closed on the watch via `sync/WatchLocationWorker` (15-min periodic +
  immediate fallback, scheduled on open, boot/replace, and wake), watch
  `ACCESS_BACKGROUND_LOCATION` second-step permission request, watch
  `ConduitSyncTriggerReceiver` handling, and phone-initiated urgent wake
  messages at `/findfamily/request-watch-location` (`ConduitWakeReceiver`).
  That fix is own-device awareness only: the member location published to
  other members is always the phone's position and the watch fix never
  enters it. Ring is device-only: phone rings watch / watch rings phone as
  conduit messages at `/findfamily/ring` (`platform/RingController`,
  alarm-stream ringtone + vibration, 60 s TTL on receive and 60 s auto-stop,
  notification Stop). UWB precision finding is device-only: "Find watch"
  (`Route.DeviceFindWatch` -> `ui/DeviceFindScreen`) / watch "Find phone",
  session params exchanged over `/findfamily/device-uwb`
  (`sync/DeviceUwbCoordinator`, `platform/DeviceUwbFinder` seam over the
  API-36 `UwbController`; distance always, azimuth arrow when present;
  unavailable pairs degrade honestly). Person/member panels never offer
  ring or UWB finding.
- Watch listing screenshots are the `group = "wear"` previews in
  `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by
  `:findfamily:metadata` into `metadata_data/photos/findfamily/wear/`.
  Phone listing screenshots are only the curated `group = "phone"` previews
  in `MetadataPreviews.kt` (map, person, Find Nearby, saved place, history,
  find-my-watch); dialogs, first-run/loading sheets and other non-store
  states are `group = "translate"` so they get translator captures without
  reaching the store / website carousel.

## Key files
### Root — entry + navigation
- com/vayunmathur/findfamily/MainActivity.kt — deep-link parsing, permission spec, permission-upgrade trigger
- com/vayunmathur/findfamily/Route.kt — sealed `Route` destinations (startup `Loading` overlay + bottom-panel person/waypoint/first-run overlays + full-screen history and UWB screens + dialog routes)
- com/vayunmathur/findfamily/Navigation.kt — `MainNavigation` over `rememberOverlayLoadingNavBackStack(host = Route.MainPage, loading = Route.Loading, ready = hasLoaded)`; `Loading`/`PersonSheet`/`WaypointSheet`/`FirstRunSheet` use `OverlayPage()` and render only panel content into the `MainPage` host's sheet, `PersonHistory` renders `PersonHistoryPage`, the `…Dialog` routes use `DialogPage()`
### data/ — Room entities + repository
- com/vayunmathur/findfamily/data/FindFamilyRepository.kt
- com/vayunmathur/findfamily/data/FFDatabase.kt
- com/vayunmathur/findfamily/data/User.kt
- com/vayunmathur/findfamily/data/Waypoint.kt
- com/vayunmathur/findfamily/data/TemporaryLink.kt
- com/vayunmathur/findfamily/data/NoShowAlert.kt
- com/vayunmathur/findfamily/data/NoShowAlertDao.kt
- com/vayunmathur/findfamily/data/Coord.kt
- com/vayunmathur/findfamily/data/LocationValue.kt
- com/vayunmathur/findfamily/data/DirectBootStore.kt
- com/vayunmathur/findfamily/data/FindFamilyDbBackupCodec.kt — platform-backup codec: `SqlCipherDbCodec` export/import plus plaintext-export sanitization (see `domain/PlatformBackup.kt`)
### domain/ — pairing auth, no-show policy, location engine & enrichment policies (pure logic)
- com/vayunmathur/findfamily/domain/PlatformBackup.kt — stock-OS backup contract (`FindFamilyPlatformBackup`): sanitized DB-only agent payload, identity/pairing/link secrets never backed up, restored people re-pair via Add Person
- com/vayunmathur/findfamily/domain/PairAuth.kt
- com/vayunmathur/findfamily/domain/NoShowPolicy.kt
- com/vayunmathur/findfamily/domain/IngestSequencing.kt — per-sender monotonic high-water sequencing for inbound fixes
- com/vayunmathur/findfamily/domain/FixPolicy.kt — WGS84 validation, 100 m accuracy gate, best-fix selection (monotonic age, accuracy, displacement), and monotonic measured-time derivation
- com/vayunmathur/findfamily/domain/MovementDetector.kt — sender moving/still state machine (acceleration + fix speed + displacement)
- com/vayunmathur/findfamily/domain/WifiAnchorPolicy.kt — stationary Wi-Fi BSSID anchor indoor drift filter (bounded 64-entry LRU table, sentinel rejection, inverse-variance refinement, and 3-fix mobile-AP escape hatch)
- com/vayunmathur/findfamily/domain/LocationProviderPolicy.kt — declarative single-listener-per-provider radio plan (active vs still network, GPS assist on coarse/silent network, GPS-only fallback, passive)
- com/vayunmathur/findfamily/domain/ForcedFixPolicy.kt — power-aware forced-fix staleness intervals and 15-minute active-check ceiling
- com/vayunmathur/findfamily/domain/WaypointMembershipPolicy.kt — accuracy-aware enter/exit hysteresis (1.2x), specificity tie-breaking, geocode reuse throttling, arrival auto-toggle membership, and entry/exit + low-battery alert rules
- com/vayunmathur/findfamily/domain/PublishCadencePolicy.kt — outbound publish deduplication and heartbeat cadence (stationary keepalive, moving throttle, roster/battery change triggers)
### device/ companion features (in sync/ + platform/ + domain/)
- com/vayunmathur/findfamily/sync/WatchLocationPublisher.kt — watch-location acquisition (`LocationManager` preferring `FUSED_PROVIDER` -> `NETWORK_PROVIDER` -> `GPS_PROVIDER` plus `PASSIVE_PROVIDER` last-known fallback, permission-gated, cadence-gated)
- com/vayunmathur/findfamily/sync/ConduitWakeReceiver.kt — urgent conduit wake receiver (`CONDUIT` permission) for `/findfamily/ring`, `/findfamily/device-uwb`, and `/findfamily/request-watch-location` on phone and watch, waking dead or cached-frozen processes
- com/vayunmathur/findfamily/sync/WatchLocationWorker.kt — 15-min periodic and immediate-fallback watch-location publish (watch only)
- com/vayunmathur/findfamily/data/WatchDeviceLocationStore.kt — phone-side latest watch-companion fix (local only)
- com/vayunmathur/findfamily/platform/RingController.kt — ring audio seam (`RingAudioPlayer`) + Android alarm-stream player, auto-stop, Stop notification
- com/vayunmathur/findfamily/platform/DeviceUwbFinder.kt — UWB capability/ranging seam (`DeviceUwbRanger`)
- com/vayunmathur/findfamily/sync/DeviceUwbCoordinator.kt — conduit session-param exchange + local ranging collection
- com/vayunmathur/findfamily/domain/WatchLocationCadence.kt — watch cadence + `RingPolicy`; `domain/DeviceUwbFinding.kt` — smoothing/stale state
- com/vayunmathur/findfamily/ui/WatchPicture.kt — circular watch avatar matching `UserPicture`/`GreenCircle` (for card and map marker)
- com/vayunmathur/findfamily/ui/WatchDeviceCard.kt — "Your watch" card matching `UserCard` (circular avatar, updated time/place, speed, `BatteryBar`; taps open `Route.WatchSheet`)
- com/vayunmathur/findfamily/ui/WatchDetailSheet.kt — stateless watch detail panel (header card, distance/accuracy, Find watch / Ring watch / Stop ringing actions)
- com/vayunmathur/findfamily/ui/WatchSheet.kt — `OverlayPage` route host for `Route.WatchSheet`
- com/vayunmathur/findfamily/ui/DeviceFindScreen.kt — live UWB find view for the paired watch

### sync/ — wear companion (both sides in this APK)
- com/vayunmathur/findfamily/sync/WearFindFamilySync.kt — phone conduit client node; all-people snapshot publish from decrypted Room state, watch-state receive, request-sync + op handling
- com/vayunmathur/findfamily/sync/WearLinkBridge.kt — watch conduit client node; snapshot receive into `data/WearFindFamilyStore`, watch-state publish, stop-sharing/refresh/request-sync messages to the phone
### Watch experience (ui/ + data/ + domain/)
- com/vayunmathur/findfamily/ui/WearMainActivity.kt — watch entry (WearShellActivity, exported=false)
- com/vayunmathur/findfamily/ui/WearRoute.kt, WearPeopleScreen.kt, WearPeopleContent.kt, WearPersonScreen.kt, WearAllMapScreen.kt, WearRelativeCanvas.kt
- com/vayunmathur/findfamily/data/WearFindFamilyStore.kt
- com/vayunmathur/findfamily/domain/WearRelative.kt
### intents/ — assistant IPC + validated entry-point contracts
- com/vayunmathur/findfamily/intents/MainActivityIntentContract.kt — validated parser for exported `MainActivity` deep links (`findfamily://add/<base26>`) and notification extras
- com/vayunmathur/findfamily/intents/GetIntent.kt
- com/vayunmathur/findfamily/intents/CreateLinkIntent.kt
### network/ — relay WebSocket + PQC E2EE transport
- com/vayunmathur/findfamily/network/Networking.kt
- com/vayunmathur/findfamily/network/NetworkingLive.kt
- com/vayunmathur/findfamily/network/NetworkingHelper.kt
- com/vayunmathur/findfamily/network/NetworkingPqc.kt
- com/vayunmathur/findfamily/network/NetworkingTracker.kt
### notifications/ — notification channels & builders
- com/vayunmathur/findfamily/notifications/FindFamilyNotificationChannels.kt
- com/vayunmathur/findfamily/notifications/LocationTrackingNotifications.kt
### service/ — Quick Settings tiles, cross-app family-location service, Wear Tile
- com/vayunmathur/findfamily/service/FamilyLocationService.kt
- com/vayunmathur/findfamily/service/SharingTileService.kt
- com/vayunmathur/findfamily/service/TrackingTileService.kt
- com/vayunmathur/findfamily/service/FindFamilyTileService.kt
### platform/ — ViewModel, tracking service, BLE/UWB hardware, reporters & schedulers
- com/vayunmathur/findfamily/platform/AppBackupAgent.kt — stock-OS backup agent (manifest `backupAgent`): sanitized `passwords-db` only via `data/FindFamilyDbBackupCodec`; no DataStore/prefs/files; raw DB + `secure_prefs` + identity DataStore excluded by `res/xml/data_extraction_rules.xml` on both channels
- com/vayunmathur/findfamily/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`) for the single merged APK
- com/vayunmathur/findfamily/platform/FindFamilyViewModel.kt
- com/vayunmathur/findfamily/platform/FindFamilyUiContract.kt
- com/vayunmathur/findfamily/platform/MapPageState.kt
- com/vayunmathur/findfamily/platform/Platform.kt
- com/vayunmathur/findfamily/platform/BootReceiver.kt
- com/vayunmathur/findfamily/platform/LocationTrackingService.kt — thin foreground service shell owning lifecycle, event-driven heartbeat loop, waypoint observer, and wiring of the four location engines below
- com/vayunmathur/findfamily/platform/LocationAcquisitionEngine.kt — Android `LocationManager` / sensor / wake-lock engine reconciling at most one listener per provider against `LocationProviderPolicy`, filtering indoor Wi-Fi drift via `WifiAnchorPolicy` + `WifiBssidMonitor`, feeding `MovementDetector` + `FixPolicy`, and running `ForcedFixPolicy` probes (15-minute ceiling evaluated on heartbeat, no exact-alarm permission)
- com/vayunmathur/findfamily/platform/WifiBssidMonitor.kt — main-looper `ConnectivityManager.NetworkCallback` (`FLAG_INCLUDE_LOCATION_INFO`) observing active Wi-Fi AP BSSID changes and disconnects without extra manifest permissions
- com/vayunmathur/findfamily/platform/LocationEnricher.kt — serialized place enrichment for self fixes, inbound peer batches, and saved-place CRUD (`MapPageState` / `FindFamilyViewModel` / service waypoint observer), with distance-throttled reverse geocoding
- com/vayunmathur/findfamily/platform/LocationPublishPipeline.kt — deduplicated outbound publishing (`PublishCadencePolicy`), self persistence + enrichment, timer/arrival auto-toggles, Direct Boot mirror seeding, and pre-unlock publishing
- com/vayunmathur/findfamily/platform/LocationInboundPipeline.kt — pair-ID sender authentication (`PairAuth`), WGS84/accuracy validation (`FixPolicy`), clock-skew clamping, per-sender sequencing (`IngestSequencing`), UWB envelope routing, and powered-off grant verification
- com/vayunmathur/findfamily/platform/LocationServiceController.kt
- com/vayunmathur/findfamily/platform/LocationTrackingDirectBoot.kt — pre-unlock tracking loop, inbound frame spooling/replay, and unlock handover
- com/vayunmathur/findfamily/platform/LocationTrackingCrowdFinding.kt — BLE tracker + powered-off finder scanners and owner polls
- com/vayunmathur/findfamily/platform/LocationProviderStatus.kt
- com/vayunmathur/findfamily/platform/FinalLocationReporter.kt
- com/vayunmathur/findfamily/platform/NoShowCheckScheduler.kt
- com/vayunmathur/findfamily/platform/PoweredOffBeacon.kt
- com/vayunmathur/findfamily/platform/PoweredOffBle.kt
- com/vayunmathur/findfamily/platform/PoweredOffScanner.kt
- com/vayunmathur/findfamily/platform/TrackerProvisioner.kt
- com/vayunmathur/findfamily/platform/TrackerBeaconScanner.kt
- com/vayunmathur/findfamily/platform/TrackerBinder.kt
- com/vayunmathur/findfamily/platform/TrackerUwbGatt.kt
- com/vayunmathur/findfamily/platform/UwbController.kt
- com/vayunmathur/findfamily/platform/UwbSessionManager.kt
### ui/ — main page + dialogs + UWB screen
- com/vayunmathur/findfamily/ui/MainPage.kt
- com/vayunmathur/findfamily/ui/MainPageContent.kt
- com/vayunmathur/findfamily/ui/MainPageActions.kt
- com/vayunmathur/findfamily/ui/MainPageCards.kt
- com/vayunmathur/findfamily/ui/MainPageEffects.kt
- com/vayunmathur/findfamily/ui/MainPageOverlays.kt
- com/vayunmathur/findfamily/ui/MainMapSlot.kt
- com/vayunmathur/findfamily/ui/MainSheetContent.kt — the host panel slot: renders the current overlay route's content via `OverlayHostSlot`, else the family list; never reads selection to swap content
- com/vayunmathur/findfamily/ui/OverlayRouteHostTest.kt (test) — route-level regression: person overlay over the persistent host keeps the map composed once and the same sheet state at its peek
- com/vayunmathur/findfamily/ui/MapView.kt
- com/vayunmathur/findfamily/ui/MainFabOverlay.kt — FAB over the map: plus (add person/place/link, dev-only tracker) menu while the family list shows, replaced by the history FAB while a person is selected (pushes `Route.PersonHistory`; the history screen itself shows no FAB)
- com/vayunmathur/findfamily/ui/MainPageOverlays.kt — transparent `TopAppBarOverlay` over the map: back button for a selection plus the Find Nearby action for a selected non-self UWB person and the GPS warning
- com/vayunmathur/findfamily/ui/FamilyListSheet.kt
- com/vayunmathur/findfamily/ui/FindFamilyLoadingSheet.kt — startup loading overlay content (`SheetLoadingContent`) for `Route.Loading`, rendered inside `MainPage`'s bottom panel over the live map
- com/vayunmathur/findfamily/ui/PersonDetailSheet.kt
- com/vayunmathur/findfamily/ui/PersonSheet.kt — bottom-panel person detail content for the `OverlayPage` route `Route.PersonSheet`, delivered into `MainPage`'s panel, not a dialog; Find Nearby is an action in the map's transparent top bar and entering history is the history FAB over the map
- com/vayunmathur/findfamily/ui/PersonHistoryPage.kt — full-screen history for `Route.PersonHistory`: its own pannable map centred on the scrubbed position plus the history scrubber; back pops to the live map
- com/vayunmathur/findfamily/ui/PersonHistoryContent.kt — stateless history page layout (scaffold + map/scrubber slots) for previews
- com/vayunmathur/findfamily/ui/WaypointSheet.kt — bottom-panel saved-place editor for the `OverlayPage` route `Route.WaypointSheet` (name/range/delete; place moves with the map centre), delivered into `MainPage`'s panel, not a dialog
- com/vayunmathur/findfamily/ui/UserCard.kt
- com/vayunmathur/findfamily/ui/UserPicture.kt — face icons via `peopleFaceRequest`: stable SHA-256 memory+disk cache keys and explicit decode size through `:library:image`, so scrolling the people list does not refetch/re-decode faces
- com/vayunmathur/findfamily/ui/AutoToggleRow.kt
- com/vayunmathur/findfamily/ui/FindFamilyWideLayout.kt
- com/vayunmathur/findfamily/ui/UwbRangingScreen.kt
- com/vayunmathur/findfamily/ui/dialogs/AddPersonDialog.kt — also hosts `decodeBase26`; stateless `AddPersonContent` for previews
- com/vayunmathur/findfamily/ui/dialogs/AddLinkDialog.kt — stateless `AddLinkContent` for previews
- com/vayunmathur/findfamily/ui/dialogs/AddTrackerDialog.kt — dev-only; stateless `AddTrackerContent` for previews
- com/vayunmathur/findfamily/ui/dialogs/NoShowAlertDialog.kt — stateless `NoShowAlertContent` for previews
- com/vayunmathur/findfamily/ui/dialogs/GpsFallbackWarningDialog.kt
- com/vayunmathur/findfamily/ui/dialogs/OutdatedPeerDialog.kt

## Verify (this module only)
```
./gradlew :findfamily:compileDevKotlin
./gradlew :findfamily:lint
./gradlew :findfamily:checkMetadata
```
- Wear Tile: `service/FindFamilyTileService` (a `MaTileService` in `:library:weartiles`) renders the nearest person's distance from self (freshest person when no self fix) from `WearFindFamilyStore`; the store requests a tile update on every new snapshot, plus 15-minute freshness. Tap opens `WearMainActivity`.
