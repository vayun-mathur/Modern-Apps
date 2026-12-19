# AGENTS.md — library/wearlink/ (':library:wearlink')

> Scoped supplement. Global rules in root `AGENTS.md` apply.

- Gradle: :library:wearlink / dir: library/wearlink/
- Package: `com.vayunmathur.library.wearlink` for the transport, plus one
  per-app protocol subpackage (e.g. `com.vayunmathur.library.wearlink.clock`)
- Entry: `WearLinkNode.kt` (Android, fixed `WearLinkRole` per device),
  `WearLinkRoles.kt` (role policy, SDP-verified paired-watch selection,
  proven-address cache), `WearLinkProtocol.kt` (pure wire),
  `conduit/WearLinkClientNode.kt` (Messenger client used by every app
  except the Watch apps)
- Wear entry shell: `WearShellActivity.kt` — every wear companion's main
  activity extends `WearShellActivity<route, store>` (`createStore()`
  warm-up, Wear Material theme + `Scaffold` host filling the theme
  background, optional watch initial permissions gating via
  `requiredPermissions()`/`onPermissionsGranted()`, and a `WearBackStack`
  route stack held in the shell: system back pops one watch level at a
  time and only finishes the activity at the root; no Bluetooth
  permission is requested by companion apps — the Watch conduit owns
  Bluetooth); each wear module keeps its concrete activity name, route
  type and screen `when`. `WearPermissionRequirement.kt` and
  `WearPermissionsGate.kt` implement the Wear OS initial permissions
  screen (round-safe `ScalingLazyColumn` with rotary scroll,
  `PositionIndicator`, optional `TimeText`, sequential step-by-step
  granting for ordered requirements such as foreground → background
  location, `ON_RESUME` re-checking, special-access Settings intents,
  and permanent-denial App Settings fallback; shared English UI strings
  live in `res/values/strings.xml`). Shared watch chrome lives in
  `WearCurvedTitle.kt` (curved top-arc screen title at 12 o'clock on
  round watches, centred top text on square watches, no clock time) and
  `WearListScaffold.kt` (top-pinned `ScalingLazyColumn` with
  `autoCentering = null`, `ItemStart`, `initialCenterItemIndex = 0`,
  `PositionIndicator`, and `WearCurvedTitle`). Shared watch action buttons live in
  `WearActionButtons.kt` (centered filled `WearFilledButton`, red
  `WearDeleteButton`, and the `wearOpenOnPhoneItem`/`wearDeleteItem`
  list helpers; the open-on-phone conduit path suffix is
  `WEAR_OPEN_ON_PHONE_PATH_SUFFIX`).
- Watch detail-screen button order (owner rule): content-specific
  actions first, then "Open on phone" as the last button, with only
  the red Delete button allowed directly after it; nothing follows
  Delete. Delete appears only where the phone can really delete over
  the app's conduit protocol (add the op end-to-end when missing);
  never a dead or fake delete button.
- Watch button theming (owner rule): action buttons follow the watch
  Material theme (`primary`/`onPrimary`); Delete alone stays red
  (`error`, white content). Buttons are icon+label pairs wherever the
  generated icon set has a fitting glyph, and the icon is tinted with
  `LocalContentColor.current` so it always matches the label text —
  never a hard-coded or mismatched tint.

## Purpose
First-party replacement for the proprietary Play-services Wearable Data
Layer. RFCOMM over already-bonded Bluetooth with fixed asymmetric roles:
the watch listens on the MAWL RFCOMM service UUID and never dials; the
phone never listens for the conduit and dials only its paired watch — a
bonded device whose SDP record offers the WearLink service UUID
(`fetchUuidsWithSdp` on bonded devices), with the proven watch address
cached and re-verified by SDP before reuse; an inconclusive SDP round
(timeout or no answer) keeps the cache and retries, and only a
definitive SDP answer without the service drops it. Each side holds one
connection and retries with the shared 1 s → 30 s exponential backoff.
The cert-bound handshake carries the sender's role (initiator = phone,
acceptor = watch) and rejects any other pairing. A held session is kept
alive honestly: the node PINGs it on a 10 s cadence and reaps it after
35 s without any inbound frame, because a killed peer process can leave
the RFCOMM stream half-open (its socket never EOFs), and an unreaped
zombie would reject every later handshake at adoption — the link would
report Connected on the dialling side while no data ever crosses. A
freshly handshaked session displaces a held one silent past the same
window. No Play services, no BLE scan/advertise, no location.

Also hosts the shared phone<->wear wire protocols that were previously
duplicated per app pair: each migrated protocol lives in
`com.vayunmathur.library.wearlink.<app>` and is consumed by both the phone
and wear app modules (which may not depend on each other). Golden-JSON
tests stay in each app module and pin the shared code's wire format.
Migrated: clock, launcher, calendar, weather, music, notes, maps, appstore, contacts, findfamily, todo, communicate, camera, email, securemail, wallet (read-only pass snapshot phone -> watch: `/wallet/passes` data item capped at 30 passes / 90,000 JSON bytes with per-field caps, `/wallet/request-sync` and `/wallet/open-on-phone` messages; golden tests in `:wallet`), openassistant (voice-query companion, appId `openassistant`: transcribed query watch -> phone, spoken-answer text phone -> watch; the engine stays on the phone), mediacontrols (Watch-app phone<->watch media-session bridge, appId `mediacontrols`: `/mediacontrols/state` session snapshots with optional `artworkHash`, `/mediacontrols/artwork` bounded downscaled JPEG album art <=128 px / <=24 KB or empty bytes when cleared, and `/mediacontrols/op` transport/volume commands), watchfaces (Watch-app face catalogue + select/push requests, appId `watchfaces`; the watch publishes installed faces and a hint-matched current face, the phone requests a face and the watch opens the system picker for on-watch confirmation — no third-party face setting; `PushFaces` is the generated Watch Face Push catalogue and a `PUSH_FACE` op from the phone is the only add path, pushed by the watch app into the system carousel). The `watchfaces/` package also holds `WatchFaceCatalogueCheck`, the pure picker-safety validator for the provider's manifest/preview contract, with a file-level test over the real manifest and previews. The findfamily protocol also carries own-device companion types: `WearWatchLocation` (watch->phone conduit data), `WearRingRequest` (ring paired own device, TTL-bound message) and `WearDeviceUwbMessage` (UWB session-param exchange; ranging is local). Remaining pairs are listed in
`docs/structure/wear-protocol-pairs.tsv`.
The contacts protocol (`contacts/WearContactsProtocol`) carries, additively,
each contact's joined messenger platforms per action (call/message/video)
and a bounded photo (≤96 px, ≤8,192 decoded bytes per contact, ≤512,000
decoded photo bytes per snapshot, letter-avatar fallback), and its handoff
request carries kind (call/message/video/email), platform and contact id;
older snapshots and handoffs decode with empty/absent defaults.

The `conduit/` package is the Watch conduit contract and core:
`ConduitProtocol` (Messenger codes/keys), `ConduitRouter` (pure
routing: registrations with caller packages, latest-data replay,
bounded queue for unregistered apps, status fan-out, counters),
`WearLinkClientNode` (drop-in `WearLinkNode` replacement over the
conduit binding; reports `NotInstalled`/`Unavailable` when the Watch
app is absent), `OpenOnPhoneContract`/`OpenOnPhoneLauncher` (the
watch open-on-phone handoff: on `WearLinkRole.PHONE`, `ConduitHost`
handles `/<appId>/open-on-phone` and camera's `OPEN_ON_PHONE` op
directly by launching the target app's exported `MainActivity` with
`EXTRA_ENTITY_ID` under `SYSTEM_ALERT_WINDOW` (`BAL_ALLOW_SAW_PERMISSION`),
so stopped and cached/backgrounded phone apps open reliably on Android
14+; when overlay permission is absent, the host delegates to its
tappable-notification fallback (`OpenOnPhoneNotifier`) and only falls
back to live-client delivery or the package-addressed `CONDUIT`
broadcast when no fallback is installed; per-app `OpenOnPhoneLauncher.launch`
separates creator and sender `ActivityOptions` for Android 15+
`PendingIntent` validation, and unregistered open requests are never
queued for stale replay; `OpenOnPhoneManifestContractTest` pins every
app's receiver, permission, package and send path), and
`ConduitHost`/`ConduitRuntime` used by the two
Watch apps' `ConduitService`s (the phone host is created with
`WearLinkRole.PHONE`, the watch host with `WearLinkRole.WATCH`),
and `ForegroundPromotion`/`startWithForegroundFallback` (the guarded
foreground-promotion and service-start logic both services use: a
denied promotion or foreground start never stops the host, and
promotion retries on the next start command or bind). Merged phone/watch pairs ship as
single APKs whose phone and watch experiences pick their side at
runtime. This module declares no Bluetooth permissions; only the
Watch apps (:watch, :watch:wear) do.

Push sync runs on three triggers, all converging on each app's
existing conduit publish path (snapshots are conduit data items;
per-app wire formats are unchanged): (1) the phone Watch app's
scheduled intent — `ConduitSync` is the contract (action
`com.vayunmathur.watch.action.SYNC_TRIGGER`, `appId` extra, no data;
receivers are exported only under the `CONDUIT` signature permission
and the sender package-addresses the intent; `ConduitSyncDispatcher`
fans it out to the merge of package-manager-discovered receivers for
the action with the registered appId->package registry — deduped by
package, the persisted registry a supplement, not the source of
truth — tolerating absent apps); (2) a phone app's own data changing (immediate publish
by that app); (3) a watch app's own data changing (immediate publish
over its conduit client, watch->phone). `ConduitWakeContract` (`ConduitWake.kt`) is the urgent-message wake
contract (`com.vayunmathur.watch.action.WAKE_MESSAGE`, `CONDUIT` signature
permission, `FLAG_INCLUDE_STOPPED_PACKAGES | FLAG_RECEIVER_FOREGROUND`)
that starts dead processes and unfreezes Android cached-frozen processes
for momentary/urgent traffic (`/findfamily/ring`, `/findfamily/request-watch-location`, `/findfamily/device-uwb`
`FIND_REQUEST`, `/openassistant/query`), while watch `*/request-sync` and
`/maps/request-region` messages arriving on the phone host also fire
`ConduitSync.ACTION` so dead/frozen phone apps wake to publish fresh
snapshots. `PendingOutboundDataCache` retains failed outbound `putData`
items and flushes them on peer `Connected`. `ConduitDataStore` is the
persistent latest-wins, size-capped mirror of the router data cache
(one store per conduit host, keyed by appId+path, restored at host
start), so data pushed while the receiving app is not running is
replayed to it on its next registration, in either direction.

## Verify
```
./gradlew :library:wearlink:testDevUnitTest
./gradlew :library:wearlink:lint
```
