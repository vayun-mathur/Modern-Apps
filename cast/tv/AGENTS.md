# AGENTS.md — cast/tv/ (':cast:tv')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `cast/tv/` + allowed shared modules. Do not root-scan.

_Install: ./install cast/tv (dev by default)._
- TV banner: `android:banner="@drawable/banner"` on the application and on `MainActivity` (Modern-Apps banner family PNGs in `drawable-xhdpi`/`drawable-xxhdpi`: shared #17191F background, purple accent chip with the `cast` launcher-icon symbol, white "MA Cast" wordmark).
- Gradle: :cast:tv / dir: cast/tv/
- Package roots present: ui, platform, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt (receiver shell — NOT a phone app; one-deep Route host, TV panel modes instead)
- Deps: :cast:protocol, :library:e2ee-p2p, :library:xr
- Metadata: metadata_data/cast-tv.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Android-TV receiver for the `cast/` sender — advertises, pairs, decodes and plays mirrored screen + handed-off media. Runs on TV, never evaluated as a phone app.
**Key features:**
- Receiver advertisement + pairing handshake (`ReceiverAdvertiser`, `ReceiverPairing`, `PairingStore`) against `:cast:protocol`
- Control channel + media loop (`ReceiverController`, `ReceiverMediaLoop`) feeding `ContentPlayer`/`AudioPlayer`/`VideoDecoder` with artwork fetch
- TV panel modes + transport overlay + now-playing UI (`PanelModes`, `TransportOverlay`, `NowPlaying`)
**Architecture / data-flow:** `service/ReceiverService` owns lifetime → `platform/ReceiverController` + `ControlChannel` → `ReceiverMediaLoop` → decoders/players → `ui/` TV surfaces; mirror input lands in `MirrorActivity`.
**Entry points + reading order:** `MainActivity.kt` → `service/ReceiverService.kt` → `platform/ReceiverController.kt` → `platform/ReceiverMediaLoop.kt` → `platform/ContentPlayer.kt`.
**Gotchas:**
- TV-only: no edge-to-edge phone chrome, D-pad focus matters, no touch assumptions
- Decoder capabilities feed back to the sender's codec negotiation — receiver bugs surface as sender quality drops; AV1/H.265 advertisement requires a hardware decoder, while H.264 (the sender's last-resort fallback) may be advertised from the software AVC decoder when no hardware H.264 decoder exists, so a TV with no AV1/H.265 hardware still gets a session
- Pairing store persists trust with `android:allowBackup="false"` and `data_extraction_rules.xml` exclusions; clearing it force-drops all senders
- The advertiser re-registers when the default network changes and notifies `ReceiverController` to refresh network/blocked UI state; `stop()` closes the control, server, and UDP media sockets and cancels jobs without blocking the main thread, while `endMediaSuspending()` and `startStreaming()` join prior media teardown under `NonCancellable` before starting new decoders; peer-supplied `StreamConfig`, `VideoCodecConfig`, `ContentSession`, and `PlayMedia` inputs are bounds-checked before reaching codecs, surfaces, or HTTPS proxy requests; the playout queue holds at most 90 frames and the media loop drains up to 64 datagrams per tick

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `android.software.leanback` is `required="false"`: leanback identifies the TV launcher experience but is not required for the receiver to pair, decode or play, and TVs report it anyway. `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the receiver UI renders in a spatial panel; on TV it renders directly, unchanged, with its D-pad focus and overscan behaviour untouched. `MirrorActivity` and `ReceiverService` are not wrapped.

## Key files
### Root — receiver shell + navigation
- com/vayunmathur/cast/tv/MainActivity.kt
- com/vayunmathur/cast/tv/Route.kt — Starting/Ready/Pairing/Connected/Failed destinations
- com/vayunmathur/cast/tv/Navigation.kt — one-deep MainNavigation host (phase → Route)
### platform/ — receiver pipeline
- com/vayunmathur/cast/tv/platform/ReceiverController.kt
- com/vayunmathur/cast/tv/platform/ReceiverUiContract.kt
- com/vayunmathur/cast/tv/platform/ReceiverRoute.kt
- com/vayunmathur/cast/tv/platform/ReceiverAdvertiser.kt
- com/vayunmathur/cast/tv/platform/ReceiverPairing.kt
- com/vayunmathur/cast/tv/platform/PairingStore.kt
- com/vayunmathur/cast/tv/platform/NetworkLabel.kt
- com/vayunmathur/cast/tv/platform/ControlChannel.kt
- com/vayunmathur/cast/tv/platform/ReceiverMediaLoop.kt
- com/vayunmathur/cast/tv/platform/ReceiverContentSession.kt
- com/vayunmathur/cast/tv/platform/MediaReceiver.kt
- com/vayunmathur/cast/tv/platform/ContentPlayer.kt
- com/vayunmathur/cast/tv/platform/AudioPlayer.kt
- com/vayunmathur/cast/tv/platform/VideoDecoder.kt
- com/vayunmathur/cast/tv/platform/ArtworkFetcher.kt
- com/vayunmathur/cast/tv/platform/MirrorActivity.kt
- com/vayunmathur/cast/tv/platform/PanelModes.kt
### service/ — receiver lifetime
- com/vayunmathur/cast/tv/service/ReceiverService.kt
### ui/ — TV surfaces (D-pad, not touch)
- com/vayunmathur/cast/tv/ui/ReceiverContent.kt
- com/vayunmathur/cast/tv/ui/ReadyScreen.kt
- com/vayunmathur/cast/tv/ui/PairingScreen.kt
- com/vayunmathur/cast/tv/ui/NowPlaying.kt
- com/vayunmathur/cast/tv/ui/Lyrics.kt
- com/vayunmathur/cast/tv/ui/PlaybackClock.kt
- com/vayunmathur/cast/tv/ui/TransportOverlay.kt
- com/vayunmathur/cast/tv/ui/Theme.kt — TV receiver theme (not DynamicTheme)

## Verify (this module only)
```
./gradlew :cast:tv:compileDevKotlin
./gradlew :cast:tv:lint :cast:tv:lintVitalRelease
./gradlew :cast:tv:detekt :cast:tv:ktlintCheck
./gradlew :cast:tv:testDevUnitTest
```
