# AGENTS.md — clock-wear/ (':clock:wear')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside
> `clock-wear/` + `clock/` (the phone side of the same feature).

- Gradle: :clock:wear (dir clock-wear/) / dir: clock-wear/ (convention: `common-conventions-wear`)
- Package roots present: ui, data, domain, platform, sync
- Entry file: ui/WearMainActivity.kt

## Why this module exists (read before changing identity)
Wear OS companion of the phone Clock (`:clock`), replacing the stock watch
clock utilities. This module deliberately uses
`applicationId = "com.vayunmathur.clock"` (the phone app's) with the shared
dev/release signing from the convention plugins: WearLink's handshake token
requires the same signing certificate on both sides, so changing either
breaks phone<->watch sync. Bootstrap is a one-time ADB sideload of this APK
onto the watch.

## Protocol
The wire protocol lives in `:library:wearlink` at
`com.vayunmathur.library.wearlink.clock.WearClockProtocol` (shared by
`:clock` and `:clock:wear`; neither app module depends on the other).
Each side's `WearClockProtocolTest` pins the same golden JSON against
that shared code.

- Snapshot + watch-state sync: conduit data items (`/clock/snapshot`, `/clock/watch-state`)
- Sync request: conduit message (`/clock/request-sync`), watch -> phone only
- Transport: Watch conduit client — `sync/WearLinkBridge.kt` uses `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so `WearMainActivity` never prompts for Bluetooth. With the Watch app absent the bridge stays `NotInstalled`/`Unavailable` and everything renders from the persisted store. App-lifecycle-bound (no Play services, no listener service)

## Watch-native vs synced (do not blur this)
- **Synced from the phone (snapshot):** world clocks (display only by
  nature) and the alarm list. A synced alarm rings on the watch only
  because `platform/WatchAlarmScheduler` arms it with the watch's own
  AlarmManager on snapshot arrival / boot / timezone or wall-clock change
  (the armed instant is recomputed in the zone then in force). The UI
  calls it armed only from persisted `ArmedAlarmRecord` proof
  (`domain/WearAlarmState.kt`);
  enabled-but-unarmed alarms are labelled display-only with the reason.
- **Watch-native (never synced):** timers (`platform/WatchTimerScheduler`
  + `WatchTimerReceiver`, presets in `domain/WatchTimerState.kt`) and the
  stopwatch. They are created, armed, paused and rung entirely on the
  watch and survive reboot via `platform/BootReceiver`.

## Verify (this module only)
```
./gradlew :clock:wear:assembleDev
./gradlew :clock:wear:testDebugUnitTest
```
