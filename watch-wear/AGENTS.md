# AGENTS.md — watch-wear/ (':watch:wear')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside
> `watch-wear/` + `watch/` (the phone side of the same app).

- Gradle: :watch:wear (dir watch-wear/) / dir: watch-wear/ (convention: `common-conventions-wear`)
- Package roots present: ui, platform, service
- Entry file: ui/WearMainActivity.kt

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
  by `platform/BootReceiver` on boot/replacement.
- Routing/protocol: `com.vayunmathur.library.wearlink.conduit` in
  `:library:wearlink`, shared with `:watch`; route key is the first
  path segment.
- The status screen renders `ConduitRuntime.state` (link state,
  registered apps, per-app counters).
- Media controls are a separate experience: `ui/MediaControlsActivity`
  (own launcher labelled "Media controls" via
  `@string/media_controls_label` with its own play/pause adaptive icon
  `@mipmap/ic_launcher_media_controls`, plus the `MEDIA_CONTROLS`
  entry, never the conduit status activity) renders phone sessions bridged by
  `service/MediaControlsBridge` over conduit appId `mediacontrols`
  (shared types in `:library:wearlink` `mediacontrols/`) and sends
  transport/seek/volume ops back; rotary crown adjusts volume.
  `platform/MediaControlsNotifier` posts the ongoing, tappable
  notification while a session exists (content intent to
  `MediaControlsActivity`, play/pause + next actions via
  `platform/MediaControlReceiver`). Watch-local session enumeration
  is unavailable without a granted listener on Wear, so controls
  cover phone-bridged sessions.
- Inbound data items are mirrored to the host's persistent
  latest-wins `ConduitDataStore` (in `:library:wearlink`), so a
  snapshot pushed while a watch app is not running replays to it on
  its next registration; watch-originated pushes to the phone land
  the same way in the phone host's store.

## Verify (this module only)
```
./gradlew :watch:wear:assembleDev
./gradlew :watch:wear:testDebugUnitTest
```
