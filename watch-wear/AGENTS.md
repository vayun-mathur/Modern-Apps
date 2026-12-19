# AGENTS.md — watch-wear/ (':watch:wear')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside
> `watch-wear/` + `watch/` (the phone side of the same app).

- Gradle: :watch:wear (dir watch-wear/) / dir: watch-wear/ (convention: `common-conventions-wear`)
- Package roots present: ui, platform, service, domain, intents
- Entry file: ui/WearMainActivity.kt
- Backup/transfer: `android:allowBackup="false"` plus deny-all `res/xml/data_extraction_rules.xml`
- Entry intent contracts: `intents/WatchWearEntryIntents.kt` validates every exported and internal component intent before consumption

## Why this module exists (read before changing identity)
Watch half of the Watch conduit — the sole phone<->watch messaging
app on the watch. It deliberately uses
`applicationId = "com.vayunmathur.watch"` (the phone app's) with the
shared dev/release signing: the WearLink handshake token and the
`com.vayunmathur.watch.permissions.CONDUIT` signature permission both
require the same signing certificate on both sides. It is the only
watch app that holds Bluetooth permissions and the only one that owns
a real `WearLinkNode` (appId `watch_conduit`, role `WATCH`: it listens
on the WearLink service record and never dials, in
`service/ConduitService` via `ConduitHost` in `:library:wearlink`).
Every other watch app reaches the phone through `WearLinkClientNode`.

## Conduit
- Local clients: signature-permission Messenger bound service
  (`service/ConduitService`, foreground `connectedDevice`), restarted
  by `platform/BootReceiver` on boot/replacement. Foreground
  promotion is best-effort via `:library:wearlink`
  `ForegroundPromotion`: a background start denied foreground state
  keeps the plain started/bound service (and its RFCOMM accept loop)
  running, and promotion retries on the next start command or bind;
  `ConduitService.start` falls back from `startForegroundService` to
  a plain start so boot/replacement receivers never throw.
  `ConduitService.onDestroy` cancels its scope and stops `MediaControlsBridge`,
  `WatchFacesBridge`, and `ConduitHost` cleanly.
- Routing/protocol: `com.vayunmathur.library.wearlink.conduit` in
  `:library:wearlink`, shared with `:watch`; route key is the first
  path segment.
- The status screen renders `ConduitRuntime.state` (link state,
  registered apps, per-app counters). Both `WearMainActivity` and
  `MediaControlsActivity` wrap their content in `:library:wearlink`'s
  `WearPermissionsGate` requiring `BLUETOOTH_CONNECT` and
  `POST_NOTIFICATIONS` (API 33+) upfront before starting post-grant
  surfaces, so permission prompts never interrupt later flows.
  `WearMainActivity` starts on
  `WearRoute.Loading` (`ui/WatchWearLoadingContent`) until
  `ConduitService.hasLoaded` (for `WearRoute.Status`) or
  `WatchFacesBridge.hasLoaded` (for `WearRoute.Faces` launches) emits,
  then resolves in place so neither screen flashes an empty state before
  initial service or PackageManager data lands.
- Media controls are a separate experience: `ui/MediaControlsActivity`
  (own launcher labelled "Media controls" via
  `@string/media_controls_label` with its own play/pause adaptive icon
  `@mipmap/ic_launcher_media_controls`, plus the `MEDIA_CONTROLS`
  entry, never the conduit status activity) renders phone sessions bridged by
  `service/MediaControlsBridge` over conduit appId `mediacontrols`
  (shared types in `:library:wearlink` `mediacontrols/`) in a single-screen
  non-scrolling three-band Now Playing layout (`ui/MediaControlsContent`,
  `ui/MediaControlsBackdrop`, `ui/MediaControlsTransportRow`,
  `ui/MediaControlsBottomRow`,
  `ui/MediaControlsVolumeArc`, `ui/MediaControlsMoreContent`, sized by
  `domain/NowPlayingLayoutMetrics` with rotary step accumulation in
  `domain/RotaryVolumeAccumulator` and multi-pass box blur in
  `domain/PixelBoxBlur`): full-bleed blurred album art (received on
  `/mediacontrols/artwork`, decoded and box-blurred off the main thread in
  `MediaControlsBridge`, matched by active session id + hash, cleared when
  absent or disconnected) with a dark readability scrim and tinted radial
  fallback, top title/artist header clearing `TimeText`, middle previous /
  play-pause (with circular progress ring) / next transport band, bottom
  volume band with a center player-switcher button when multiple sessions
  are active, and a right-edge curved volume arc. Rotary crown rotation
  adjusts volume on Now Playing matching stock Wear OS direction (positive
  `verticalScrollPixels` increases volume; Android's `RotaryEncoderInputMapper`
  handles 180-degree wrist rotation automatically; `onGenericMotionEvent`
  fallback in `MediaControlsActivity`) and scrolls the round
  `ScalingLazyColumn` player switcher (`MediaControlsMoreContent`, showing
  all active players with app name, track/artist subtitle, and
  playing/selected indicator) while that page is open. It sends
  transport/seek/volume/session-select ops back.
  `platform/MediaControlsNotifier` posts the ongoing, tappable
  notification and `OngoingActivity` indicator only while a session is
  actively playing (cancelling it when paused or idle) (content intent to
  `MediaControlsActivity`, play/pause + next actions via
  `platform/MediaControlReceiver`) and attaches a Wear OS
  `OngoingActivity` (animated equalizer icon `ic_media_ongoing_animated` /
  static `ic_media_ongoing_static`, touch intent to
  `MediaControlsActivity`, track-title status chip, player title) while
  `active.isPlaying` is true, deduplicated by `domain/MediaSurfaceKey`
  so periodic progress ticks do not restart the animation.
  `service/MediaComplicationService` exposes a push-driven Now Playing
  watch-face complication (`SHORT_TEXT`, `LONG_TEXT`, `SMALL_IMAGE`,
  `MONOCHROMATIC_IMAGE`, `UPDATE_PERIOD_SECONDS = 0`) formatted by
  `domain/MediaComplicationFormatter`, opening `MediaControlsActivity` on
  tap; `MediaControlsBridge` requests complication refreshes only when
  `MediaSurfaceKey` changes. Watch-local session enumeration
  is unavailable without a granted listener on Wear, so controls
  cover phone-bridged sessions.
- Inbound data items are mirrored to the host's persistent
  latest-wins `ConduitDataStore` (in `:library:wearlink`), so a
  snapshot pushed while a watch app is not running replays to it on
  its next registration; watch-originated pushes to the phone land
  the same way in the phone host's store.

## Watch faces
- This app is a watch-face provider: 34 original faces
  (`WatchFaceSpec`, one `WatchFaceService` per face in
  `service/WatchFaceServices.kt`, shared `CanvasRenderer2` in
  `service/WatchFaceRenderer.kt` plus `WatchFaceExtraRenderer` and
  `WatchFaceArtRenderer` for the later families) declared in the manifest with
  `BIND_WALLPAPER` + `android.service.wallpaper.WallpaperService` +
  the standard `WATCH_FACE` category, `@xml/watch_face` wallpaper
  meta-data and own vector previews (`res/drawable/face_*_preview`).
  The system picker therefore offers them from the Watch app; when
  one is the system selection, the watch launcher home shows it.
  The 34 cover the full stock Create Watch Face (rwf) inventory as
  original redraws, so no rwf face is missed once rwf is removed.
- Faces are redraws written for this repo (own Canvas drawing from
  `domain/WatchFaceGeometry`, system fonts). No stock (Google) face
  code, fonts, images or previews are shipped; the stock-face
  inventory lives in the local, gitignored `analysis/rwf/INVENTORY.md`.
- Arts & Culture, Create and Stephen Curry are visual-only redraws:
  static/parametric form with no live artwork feed, no generative
  service, and no branding or likeness.
- No complication slots or user styles yet; faces render clock-only
  (Modular's and Bold Utility's rows are weekday/date/seconds from
  the clock itself).
- Watch Face Format versions of all 34 faces live in `watch-faces/`
  (one resource-only APK per face, `:watch-faces-*`, WFF v4; see
  `watch-faces/README.md`). Delivery is Watch Face Push, initiated
  only from the phone Watch app: its `PUSH_FACE` conduit op names a
  face from `PushFaces` (`:library:wearlink` `watchfaces/`, generated
  by `watch-faces/generate_wff.py`), and `service/WatchFacesBridge`
  hands it to `service/WatchFacePushInstaller`, which adds/updates
  the validated APK bundled from `watch-faces/apks/` (assets, with
  its Push validation token) through `androidx.wear.watchfacepush`
  under package `com.vayunmathur.watch.watchfacepush.<name>`. This
  app has no add-face UI and never pushes on open; a pushed face
  joins the system carousel and is selected there. The Jetpack
  services above remain the catalogue/picker faces; the paths
  below enumerate wallpaper services, which WFF faces do not
  declare.
- Face selection: `service/WatchFacesBridge` enumerates installed
  faces from public PackageManager metadata (disabled packages are
  not enumerated, so a disabled provider contributes no faces and is
  never waited on), matches the current face only from an
  opportunistic secure/global hint, publishes the catalogue to the
  phone (appId `watchfaces`), and validates select requests against
  that catalogue. `platform/FacePickerOpener` opens the stock system
  picker for a requested face with an explicit-component
  live-wallpaper change intent addressed to the sysui all-faces
  picker (`WatchFacePickerAllFacesActivity` in
  `com.google.android.wearable.sysui`, the default handler for that
  action), carrying the requested face as the live-wallpaper
  component extra for preselection, falling back to the plain
  live-wallpaper chooser and then to the in-app face list
  (`ui/WatchFacesContent`, `WearRoute.Faces`, via
  `ui/FacePickerActivity`); the user confirms the switch in system UI.
  An implicit live-wallpaper change intent is never fired: it
  resolves to a per-face editor instead of the all-faces list.
  Phone-initiated requests reach `ui/FacePickerActivity` through
  `platform/FacePickerRequest` (checks process foreground visibility
  first: posts a tappable notification directly when not foreground so
  Android 14+ silent BAL aborts never drop the request, and sends the
  pending intent with API 34+ opt-ins when foreground with notification
  fallback): a direct activity start from the conduit callback is
  refused by the platform background-activity rules, so no picker
  appears for phone requests without that delivery.
  No third-party app can set the current face directly, and no
  candidate ever targets a specific third-party editor component.
  The system picker's "Add new" entry is a system surface outside
  this app: it opens the stock Create Watch Face editor flow, so with
  that app disabled it can stall in the system UI; the Watch app's
  own face list and picker path do not use that entry.
- Picker safety: every face service keeps `BIND_WALLPAPER`, the
  wallpaper action/category, a non-blank label, a resolving
  `@xml/watch_face` descriptor, and matching square previews with
  positive intrinsic/viewport sizes.
  `WatchFaceCatalogueCheck` (in `:library:wearlink` `watchfaces/`)
  is the pure validator; its file-level test reads the real manifest,
  strings and preview vectors.

## Verify (this module only)
```
./gradlew :watch:wear:compileDevKotlin :watch:wear:lint :watch:wear:lintVitalRelease :watch:wear:testDevUnitTest :watch:wear:detekt :watch:wear:ktlintCheck
```
Unit tests for the catalogue validator also run in `:library:wearlink`
(`WatchFaceCatalogueFilesTest`).
