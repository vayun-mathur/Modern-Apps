# AGENTS.md — watch/ (':watch')

> Scoped supplement. Global rules in root `AGENTS.md` apply.

- Gradle: :watch / dir: watch/
- Package roots present: ui, platform, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:wearlink
- Face previews: `res/drawable/face_*_preview` (identical copies of the watch provider's own preview vectors, for the phone face list)
- Metadata: metadata_data/watch.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Phone half of the Watch conduit — the sole phone<->watch
messaging app on the phone. It is the only phone app that holds
Bluetooth permissions and the only one that owns a real
`WearLinkNode` (appId `watch_conduit`, role `PHONE`: it dials its
SDP-verified paired watch and never listens for the conduit, in
`service/ConduitService`
via `ConduitHost` in `:library:wearlink`). Every other app reaches
the watch through `WearLinkClientNode` bound to this app's conduit
service.
**Architecture / data-flow:** `service/ConduitService` (foreground,
`connectedDevice`) hosts `ConduitHost` -> `ConduitRouter`, which
routes by first path segment between local Messenger clients and
the peer, and stops `MediaSessionBridge` and `WatchFacesBridge` in
`onDestroy()`. `platform/BootReceiver` restarts it on boot/replacement.
Foreground promotion is best-effort via `:library:wearlink`
`ForegroundPromotion`: a background start denied foreground state
keeps the plain started/bound service, its dial loop and the sync
scheduler running, and promotion retries on the next start command
or bind; `ConduitService.start` falls back from
`startForegroundService` to a plain start so boot/replacement
receivers never throw.
The status screen (`ui/WatchStatusContent`) renders `ConduitRuntime.state`
(link state, registered apps, per-app counters) inside
`DesktopMaxWidthContainer` with a two-column wide-screen layout on
medium+ widths, and offers the Bluetooth permission grant.
**Media controls (phone half):** `service/MediaNotificationListenerService`
holds the user-granted notification-listener component that makes
`service/MediaSessionBridge` a valid `MediaSessionManager.getActiveSessions`
caller. `service/ConduitService` starts the bridge with the conduit
host (as the watch half does), so `mediacontrols` is registered
whenever the host runs, not only while `MainActivity` or the listener
is alive. The bridge snapshots active `MediaController`s, publishes
`MediaControlsState` over the conduit (appId `mediacontrols`, shared
types in `:library:wearlink` `mediacontrols/`), republishes on every
conduit connect, and applies watch
transport/seek/volume ops on the real controllers and `AudioManager`.
The `Media` route (`ui/MediaControlsScreen`) shows grant state and
sessions and offers the `ACTION_NOTIFICATION_LISTENER_SETTINGS`
trampoline. No privileged media permission is used.
**Scheduled push sync:** `service/ConduitSyncScheduler` (started by
`ConduitService`) discovers sync-capable apps from the package
manager (broadcast receivers answering `ConduitSync.ACTION` under
the `CONDUIT` signature permission, via the manifest `<queries>`
entry for that action), merged with the persisted registration
registry (`ConduitSyncRegistry`, a supplement naming appIds for
registered packages), and fires the `ConduitSync.ACTION` intent at
each app on three triggers: the RFCOMM link connecting, a phone app
registering, and `service/ConduitSyncWorker`'s 15-minute WorkManager
period. Manifest receivers wake apps that have never run since
install/reboot. Absent apps are tolerated; the intent carries only
the appId.
**Watch faces (phone side):** The `Faces` route (`ui/FacesScreen` →
`ui/FacesContent`) renders the face catalogue the watch publishes over
the conduit (appId `watchfaces`, shared types in `:library:wearlink`
`watchfaces/`) in an adaptive `LazyVerticalGrid` (single column on
phones, multi-column on tablets/foldables): every installed face's
label/component, our 34 faces with preview art decoded off the main
thread from this app's own bundled copies of the provider preview
vectors (`platform/FacePreviews`, keyed by service simple class name),
and the watch's hint-matched current face when it identifies one
(unidentified means no badge, never a guess). Tapping a face sends a
select request via `service/WatchFacesBridge`; the watch delivers the
picker open through a background-launch-safe pending intent (tappable
notification fallback) and the user confirms the switch there. No
public Wear OS API lets a third-party app set the current face, so this
app never claims to set it. The route is also the only place faces are
added: its "Add watch face" section lists the Watch Face Push faces
(`PushFaces` in `:library:wearlink` `watchfaces/`), and "Add to watch"
sends a `PUSH_FACE` op; the watch pushes its bundled validated APK into
the system carousel. The watch app has no add-face UI and never pushes
on open.
**Entry points + reading order:** `Route` (`Loading` resolves in place to `Status` once `ConduitService.hasLoaded` emits) → `MainActivity.kt`
→ `Navigation.kt` (`rememberLoadingNavBackStack` with `LoadingPage()` rendering `ui/WatchLoadingScreen.kt`) → `ui/WatchStatusScreen.kt`; service side:
`service/ConduitService.kt` → `:library:wearlink` conduit package.
**Gotchas:**
- `applicationId com.vayunmathur.watch` and the signing key are shared
  with `:watch:wear` on purpose: the handshake token and the
  `com.vayunmathur.watch.permissions.CONDUIT` signature permission
  both require one identity.
- Do not add Bluetooth permissions anywhere else. wearlink declares
  none; this app and :watch:wear are the only Bluetooth holders.
- This APK packages arm64-v8a + armeabi-v7a (`nativeAbis { armv7 = true }`):
  its datastore/graphics-path .so's otherwise ship arm64-only, and the
  fleet install pushes this APK to the 32-bit Pixel Watch 5, which rejects
  an arm64-only APK at install. `:watch:wear` carries the armeabi-v7a
  graphics-path lib via its own `abiFilters`.

## Key files
### Root — entry + navigation
- com/vayunmathur/watch/MainActivity.kt
- com/vayunmathur/watch/Navigation.kt
- com/vayunmathur/watch/Route.kt
### service/ — conduit host, sync scheduler, media + face bridges
- com/vayunmathur/watch/service/ConduitService.kt
- com/vayunmathur/watch/service/ConduitSyncScheduler.kt
- com/vayunmathur/watch/service/ConduitSyncWorker.kt
- com/vayunmathur/watch/service/MediaNotificationListenerService.kt
- com/vayunmathur/watch/service/MediaSessionBridge.kt
- com/vayunmathur/watch/service/WatchFacesBridge.kt — watchfaces conduit client (catalogue in, select/push ops out)
### platform/ — boot restart + face previews
- com/vayunmathur/watch/platform/BootReceiver.kt
- com/vayunmathur/watch/platform/FacePreviews.kt — own-face preview resource map + cached bitmap decoding
### ui/ — status, media, and face screens
- com/vayunmathur/watch/ui/WatchLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (home app bar + scaffold refresh indicator, clean empty body)
- com/vayunmathur/watch/ui/WatchStatusScreen.kt + WatchStatusContent.kt
- com/vayunmathur/watch/ui/MediaControlsScreen.kt
- com/vayunmathur/watch/ui/MediaControlsContent.kt
- com/vayunmathur/watch/ui/FacesScreen.kt + FacesContent.kt — adaptive face catalogue grid; taps send select/push requests

## Verify (this module only)
```
./gradlew :watch:compileDevKotlin
./gradlew :watch:lint
./gradlew :watch:checkMetadata
```
