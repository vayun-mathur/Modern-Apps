# AGENTS.md — cast/ (':cast')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `cast/` + allowed shared modules. Do not root-scan.

_Install: ./install cast (dev by default)._
- Gradle: :cast / dir: cast/
- Package roots present: ui, data, domain, platform, network, intents, service
- TV banner: `android:banner="@drawable/banner"` on the application and on `.LauncherAlias` (Modern-Apps banner family PNGs in `drawable-xhdpi`/`drawable-xxhdpi`: shared #17191F background, purple accent chip with the `cast` launcher-icon symbol, white "MA Cast" wordmark).
- Entry files: CastApplication.kt, MainActivity.kt (`FormFactor.isTv` routes phones to `Navigation` and TVs to `ui/TvNavigation`), Route.kt, Navigation.kt
- Deps: :library:aosp-stubs, :cast:protocol, :sdk:cast, :library:e2ee-p2p, :library:tv, androidx.media3.exoplayer
- Metadata: metadata_data/cast.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Single app for offline screen mirroring and media handoff over your own Wi-Fi — runs as the sender on phones (`-PformFactor=phone`) and as the receiver on Android TV / Google TV (`-PformFactor=tv`), with an E2EE session and pairing-code-bound handshake and no internet. Sibling `:cast:protocol` owns the wire; `:sdk:cast` is the third-party handoff API.
**Key features:**
- Mirroring pipeline: screen capture → video/audio encoders (`platform/mirror/`) → RTP sender → TV; codec negotiated from the receiver's advertised capabilities (preference AV1, then H.265, then H.264 as the last-resort fallback for a TV with no AV1/H.265 decoder) so the phone sends full resolution; a receiver that advertises no video codec is refused by name, never assumed to decode H.264
- Content casting (`CastContentSession`, `MediaProxyServer`) so other apps hand media off through `:sdk:cast`
- Discovery + pairing UI, Quick Settings tile start/stop, remote-display provider for system routing
**Architecture / data-flow:** `Navigation.kt` starts on `Route.Loading` (`CastLoadingScreen`) via `rememberLoadingNavBackStack` until `CastViewModel.hasLoaded` flips true as soon as initial session state hydrates or `startScan()` begins, then resolves in place to `Route.Cast` with `isScanning = true` (`AppScaffold(isRefreshing = true)` and scanning state while mDNS discovery runs); `ui/` picker/status → `platform/CastViewModel` (+ `CastUiContract`) + `platform/CastController` → `platform/MirrorClient`/`CastConnection` over `network/` UDP + control sockets, framed by `:cast:protocol` (`StreamingSession`, `Pairing`); `service/CastService` + `ContentCastService` own the session lifetime.
**Entry points + reading order:** `Route` (`Loading` / `Cast`) → `MainActivity.kt` → `Navigation.kt` → `platform/CastController.kt` → `platform/mirror/MirrorEngine.kt` → `network/ControlSocket.kt`.

## Phone and TV form factors
`platform/FormFactor.isTv` routes `MainActivity` at runtime: phones run the sender (`Navigation` / `CastViewModel` / `CastService`), and Android TV / Google TV devices run the receiver (`ui/TvNavigation` / `ReceiverController` / `service/ReceiverService` / `platform/MirrorActivity`) with `CastTvTheme` and `edgeToEdge = false`. `CastApplication` only hides `.LauncherAlias` on MAOS phones (never on TV). No spatial/XR build.

**Gotchas:**
- Encoder support varies by device (`mirror/EncoderSupport`) — capability checks before assuming codecs
- Screen-capture consent is one-shot per session (`MirrorConsentActivity`); losing it mid-mirror kills the stream
- Keep `:cast:protocol` untouched from here — wire changes need sender + TV receiver updated together
- Discovery resolves are de-duplicated per instance, expire after 10 s, devices stale after 45 s are evicted, and a default-network change restarts the browse; connects retry 3 times with capped exponential backoff, are cancellable via `disconnect`, handshake steps time out at 10 s and stream configuration at 5 s, and the RTCP loop drops a mirror after 45 s without feedback

## Key files
### Root — entry + navigation
- com/vayunmathur/cast/CastApplication.kt — hides the `.LauncherAlias` launcher entry when the OS grants `REMOTE_DISPLAY_PROVIDER` (MAOS only; ordinary installs keep the icon)
- com/vayunmathur/cast/MainActivity.kt
- com/vayunmathur/cast/Navigation.kt
- com/vayunmathur/cast/Route.kt
### data/ — preferences owner
- com/vayunmathur/cast/data/CastPrefs.kt — single DataStore preferences owner (target TV, sender id, per-TV pairing keys, demoted codecs, notification prompt flag) with corruption recovery
### intents/ — exported entry-point validation
- com/vayunmathur/cast/intents/CastIntentContract.kt — validates `CastPickerActivity` caller labels and `CastRemoteDisplayService` bind actions
### domain/ — device + client state
- com/vayunmathur/cast/domain/CastDevice.kt
- com/vayunmathur/cast/domain/ClientState.kt
### network/ — transports
- com/vayunmathur/cast/network/CastUdpTransport.kt
- com/vayunmathur/cast/network/ControlSocket.kt
### platform/ — controller, sessions, discovery, proxy
- com/vayunmathur/cast/platform/CastViewModel.kt
- com/vayunmathur/cast/platform/CastUiContract.kt
- com/vayunmathur/cast/platform/CastController.kt
- com/vayunmathur/cast/platform/CastConnection.kt
- com/vayunmathur/cast/platform/CastSessionTypes.kt
- com/vayunmathur/cast/platform/CastSessionWatch.kt
- com/vayunmathur/cast/platform/CastCodecNegotiation.kt
- com/vayunmathur/cast/platform/CastContentSession.kt
- com/vayunmathur/cast/platform/CastMirrorSession.kt
- com/vayunmathur/cast/platform/MirrorClient.kt
- com/vayunmathur/cast/platform/MediaProxyServer.kt
- com/vayunmathur/cast/platform/CastPickerActivity.kt
- com/vayunmathur/cast/platform/CastPairActivity.kt
- com/vayunmathur/cast/platform/CastDesktopDisplay.kt
- com/vayunmathur/cast/platform/discovery/CastDiscoveryManager.kt
### platform/mirror/ — capture + encoders + sender
- com/vayunmathur/cast/platform/mirror/MirrorEngine.kt
- com/vayunmathur/cast/platform/mirror/MirrorSource.kt
- com/vayunmathur/cast/platform/mirror/ScreenCapture.kt
- com/vayunmathur/cast/platform/mirror/VideoEncoder.kt
- com/vayunmathur/cast/platform/mirror/AudioEncoder.kt
- com/vayunmathur/cast/platform/mirror/PcmAudioEncoder.kt
- com/vayunmathur/cast/platform/mirror/OpusEncoder.kt
- com/vayunmathur/cast/platform/mirror/EncoderSupport.kt
- com/vayunmathur/cast/platform/mirror/StreamSender.kt
- com/vayunmathur/cast/platform/mirror/MirrorGeometry.kt
- com/vayunmathur/cast/platform/mirror/MirrorConsentActivity.kt
- com/vayunmathur/cast/platform/mirror/MirrorTileService.kt
### platform/remotedisplay/ — system display routing
- com/vayunmathur/cast/platform/remotedisplay/MaRemoteDisplayProvider.kt
- com/vayunmathur/cast/platform/remotedisplay/CastSystemDisplay.kt
### service/ — session services
- com/vayunmathur/cast/service/CastService.kt
- com/vayunmathur/cast/service/ContentCastService.kt
- com/vayunmathur/cast/service/CastRemoteDisplayService.kt
- com/vayunmathur/cast/service/ClientResourceResolver.kt
### ui/ — picker + status + pairing
- com/vayunmathur/cast/ui/CastLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (Cast top bar, disabled refresh action, scaffold refresh indicator, empty content area)
- com/vayunmathur/cast/ui/CastScreen.kt
- com/vayunmathur/cast/ui/CastPickerContent.kt
- com/vayunmathur/cast/ui/CastDeviceRow.kt
- com/vayunmathur/cast/ui/CastContent.kt
- com/vayunmathur/cast/ui/CastMirrorStatusCard.kt
- com/vayunmathur/cast/ui/CastPairCodeCard.kt
- com/vayunmathur/cast/ui/CastPairDialog.kt
### TV receiver (platform/ + service/ + ui/)
- com/vayunmathur/cast/platform/FormFactor.kt — phone vs TV detection
- com/vayunmathur/cast/service/ReceiverService.kt — foreground receiver service
- com/vayunmathur/cast/platform/ReceiverController.kt, ReceiverUiContract.kt, ReceiverRoute.kt, ReceiverAdvertiser.kt, ReceiverPairing.kt, ReceiverContentSession.kt, ReceiverMediaLoop.kt, ControlChannel.kt, MediaReceiver.kt, MirrorActivity.kt, VideoDecoder.kt, AudioPlayer.kt, ContentPlayer.kt, ArtworkFetcher.kt, PairingStore.kt, PanelModes.kt, NetworkLabel.kt
- com/vayunmathur/cast/ui/TvNavigation.kt, ReceiverContent.kt, ReadyScreen.kt, PairingScreen.kt, NowPlaying.kt, TransportOverlay.kt, Lyrics.kt, PlaybackClock.kt, Theme.kt

## Verify (this module only)
```
./gradlew :cast:compileDevKotlin
./gradlew :cast:lint
./gradlew :cast:checkMetadata
```
