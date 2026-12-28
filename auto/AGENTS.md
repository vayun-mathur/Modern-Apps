# AGENTS.md — auto/ (':auto')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `auto/` + allowed shared modules. Do not root-scan.

_Install: ./install auto (dev by default)._
- Gradle: :auto / dir: auto/
- Package roots present: data, domain, intents, network, notifications, platform, service, telephony, ui
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :auto:protocol, :library:carhost
- Metadata: metadata_data/auto.md (present)
- Rust: no / screenshotTest: yes (phone home-status/pairing/pinned-apps/loading previews + car Coolwalk dashboard/hosted-app/app-launcher/notifications/phone/media-browser/in-call previews in `ui/MetadataPreviews.kt` and `ui/TranslatePreviews.kt`)

## Overview
**Purpose:** Car head-unit projection (Android Auto compatible) — NOT a phone app. Projects driving-safe nav/media/call UI to the car display over USB or wireless; test with `./dhu` (Desktop Head Unit loopback), not on a phone screen.
**Key features:**
- USB + wireless transports (`network/UsbConnector`/`WifiDirectConnector`, `HeadUnitServer`) speaking the GAL protocol in `:auto:protocol` (framing, TLS, video/input/sensor codecs)
- Universal third-party Android Auto host: discovers every installed `androidx.car.app.CarAppService` (any category, negotiating API level against `AppInfo` and refusing only on `SecurityException`), every `MediaBrowserService` / Media3 `MediaLibraryService` media app via `platform/CarMediaBrowserHost.kt`, universal third-party messaging notifications (`CATEGORY_MESSAGE` / `MessagingStyle` / `CarExtender`) with Read Aloud, Mark Read, and Quick Reply, plus a built-in Coolwalk Phone / Dialer (`platform/CarPhoneDirectory.kt` + `ui/CarPhoneScreen.kt`)
- Coolwalk / Cielo car launcher (`ui/LauncherRoot.kt` + `ui/LauncherRouteBody.kt` + `ui/CarTheme.kt`): adaptive `80dp` bottom (`800x480`) or left vertical (`widthDp >= 880dp`, aspect `>= 1.67`) pitch-black navigation rail with launcher/dashboard toggle, optional Assistant mic button, 4-slot circular `52dp` hotseat dock, ongoing call/media rail widget (`ui/CarRailWidget.kt`), and clickable status bar cluster (`ui/CarRailStatusCluster.kt`); split-screen dashboard (`ui/CarDashboard.kt`: `466dp` nav map + turn overlay on left, `304dp` right pane stacking call/message/media cards on compact `800x480`), edge-to-edge `800x400` compact (or `24dp` rounded widescreen) full-screen surfaces for the 4×3 circular-icon app launcher (`ui/LauncherHomeGrid.kt`), grouped Notification Center with monogram avatars, app badges, relative timestamps, TTS speaking state, and 1-tap Quick Reply chips (`ui/CarNotificationsScreen.kt`, `ui/CarNotificationMessageCard.kt`), 4-tab Phone / Dialer (`Favorites` 3–4 column contact tiles, directional `Recents`, A–Z quick-jump `Contacts`, and T9 `Dialpad` with live contact matching in `ui/CarPhoneScreen.kt`, `ui/CarPhoneFavoritesPane.kt`, `ui/CarPhoneContactsPane.kt`, `ui/CarPhoneDialpadPane.kt`), generic Media Browser & Now Playing with `ContentResolver` LRU artwork decoding, Android Auto `MediaConstants` section/grid/explicit/downloaded parsing, dynamic WCAG AA album-art accent palette (`domain/CarArtworkPalette.kt`), persistent bottom mini-player dock, interactive scrubbable progress bar, custom playback actions, and Up Next queue panel (`ui/CarMediaAppScreen.kt`, `ui/CarMediaBrowsePane.kt`, `ui/CarMediaBrowseGridCard.kt`, `ui/CarMediaBrowseRow.kt`, `ui/CarMediaMiniDock.kt`, `ui/CarMediaNowPlayingPane.kt`, `ui/CarMediaScrubBar.kt`, `ui/CarMediaTransportBar.kt`, `ui/CarMediaQueuePanel.kt`), full-screen In-Call view with caller display-name lookup and inline DTMF keypad overlay (`ui/CarInCallScreen.kt`, `ui/CarInCallActionsBar.kt`, `ui/CarInCallKeypadOverlay.kt`), and hosted-app container (`ui/AppScreen.kt`)
- Car cards: nav guidance, universal multi-app media now-playing + capture, call cards, messaging with TTS read-aloud / mark-read / voice & quick reply, sensor feed (speed/gear/night-mode)
- Role negotiation (MAOS host vs mirror), pairing flow, boot/startup services, `telephony/` in-call services for car calls
**Architecture / data-flow:** Transports → `:auto:protocol` codecs/sessions → `platform/` channels (video/audio/input/sensor/nav/media/messaging) → `HostManager`/`HostSession` (owned by `service/CarAppHostSession`) + `platform/CarMediaBrowserHost` + `service/CarLauncherMessageMirror` + card pushers → car display; `service/ProjectionService` owns the session, `platform/AutoViewModel` (+ `PairingViewModel`) drives `ui/` phone-side pairing/status. Phone startup holds `Route.Loading` (`ui/AutoLoadingScreen.kt`, keeping `AutoScreen`'s top app bar inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` over a clean empty body) via `rememberLoadingNavBackStack` until `AutoViewModel.hasLoaded` flips true after initial `AutoSessionState` synchronization, then crossfades (`LoadingPage()`) to `Route.Home`. `PinnedAppsScreen` gates its empty state on `PinnedAppsViewModel.hasLoaded`, and the car launcher (`ui/LauncherRoot.kt`) holds `Route.Loading` beside `LauncherBottomBar` via `rememberLoadingNavBackStack` until `CarLauncherState.hasLoadedDiscovered` flips true, then routes across `Route.LauncherHome`, `Route.AppLauncher`, `Route.Notifications`, `Route.Phone`, `Route.InCall`, `Route.MediaApp(appId)`, and `Route.App(appId)` under `CarTheme(darkTheme = nightDark)`.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `service/CarAppHostSession.kt` → `service/ProjectionService.kt` → `network/HeadUnitServer.kt` → `:auto:protocol` `GalConnection.kt`.
**Gotchas:**
- Never evaluate this module on a phone screen — `./dhu` is the loop; car-display geometry comes from the head unit
- Driver-distraction rules constrain the car UI (cards, not free navigation) — keep car surfaces templated
- Connection teardown/reconnect (USB unplug, wireless drop) is the main bug surface; `ReconnectBackoff` + reset receivers matter

## Key files
### Root — entry + navigation
- com/vayunmathur/auto/MainActivity.kt
- com/vayunmathur/auto/Navigation.kt
- com/vayunmathur/auto/Route.kt — Loading + phone Home/Pairing/PinnedApps + car LauncherHome/AppLauncher/Notifications/Phone/InCall/MediaApp(appId)/App(appId) (car stack synced from CarLauncherState.selectedApp and navigateCarRoute)
### data/ + domain/ — preferences, pin-picker state, and pure car UI logic
- com/vayunmathur/auto/data/AutoPrefs.kt — sole DataStore/SharedPreferences owner with corruption recovery and fail-closed defaults
- com/vayunmathur/auto/data/PinnedAppsPrefs.kt — atomic car-dock pin ordering backed by `AutoPrefs`
- com/vayunmathur/auto/domain/PinnedAppsViewModel.kt — off-main car-app discovery and pin-picker state
- com/vayunmathur/auto/domain/CarArtworkPalette.kt — pure dominant album-art accent extractor guaranteeing WCAG AA (>= 4.5:1) contrast on dark scrims and button ink
- com/vayunmathur/auto/domain/CarUiFormatters.kt — pure helpers for contact monograms, deterministic avatar/app colors, relative timestamps, conversation grouping, dialpad formatting/T9 matching, DTMF digits, A–Z indexing, and media browse section/grid grouping
### intents/ — validated exported IPC and host-launch contracts
- com/vayunmathur/auto/intents/AutoEntryIntents.kt — validated contracts for `MainActivity`, `BootReceiver`, startup chain services/receivers, `DeepLinkResolverActivity`, Bluetooth MAC sanitization, and `ICarHost.startCarApp`
### network/ — head-unit transports
- com/vayunmathur/auto/network/HeadUnitServer.kt
- com/vayunmathur/auto/network/TransportIntake.kt
- com/vayunmathur/auto/network/UsbConnector.kt
- com/vayunmathur/auto/network/WifiDirectConnector.kt
### platform/ — host, cards, channels, pairing, receivers
- com/vayunmathur/auto/platform/HostSession.kt — one hosted car-app session with `AppInfo` API-level negotiation and automatic `MaosCarHostBridgeClient` fallback when direct host validation refuses on MAOS
- com/vayunmathur/auto/platform/HostSessionBinders.kt — car-app host AIDL binder factories (`ICarHost`, `IAppHost`, `INavigationHost`, `IConstraintHost`, `IMediaPlaybackHost`, `ISuggestionHost`) owned by `HostSession`
- com/vayunmathur/auto/platform/MaosCarHostBridgeClient.kt — system-app-gated client for MAOS's UID-1000 `MaosCarHostBridge` (`com.vayunmathur.maos.CAR_HOST_BRIDGE`), speaking `ICarHostBridge` over `IBinder.transact`
- com/vayunmathur/auto/platform/HostTaskStack.kt — host-side mirror of the 5-template car-app task quota
- com/vayunmathur/auto/platform/HostManager.kt — multi-app host fan-in
- com/vayunmathur/auto/platform/CarAppDiscovery.kt — universal discovery (`CarAppService` any category, `MediaBrowserService` / `MediaLibraryService`, built-in Phone)
- com/vayunmathur/auto/platform/CarArtworkLoader.kt — bounded LRU bitmap decoder for raw bytes and local `content://`/`android.resource://` URIs via `ContentResolver` (never HTTP) + cached `CarArtworkPalette` extraction
- com/vayunmathur/auto/platform/CarMediaBrowserHost.kt — generic Media3 `MediaBrowser` host for third-party and first-party media apps (sends standard Android Auto `LibraryParams` root hints with `null` fallback, parses `MediaConstants` extras, and exposes custom actions & Up Next queue controls)
- com/vayunmathur/auto/platform/CarMediaMetadataExtras.kt — Android Auto `MediaConstants` extra parser (`CONTENT_STYLE_*`, `IS_EXPLICIT`, `DOWNLOAD_STATUS`) and custom-action / Up Next queue extractors
- com/vayunmathur/auto/platform/CarPhoneDirectory.kt — permission-gated Recents, Contacts/Favorites, caller display-name lookup, and `TelecomManager.placeCall` directory
- com/vayunmathur/auto/service/CarAppHostSession.kt — session-scoped host owner
- com/vayunmathur/auto/platform/AutoViewModel.kt
- com/vayunmathur/auto/platform/PairingViewModel.kt
- com/vayunmathur/auto/platform/AutoConnectionState.kt
- com/vayunmathur/auto/platform/AutoSessionState.kt
- com/vayunmathur/auto/platform/CarDisplay.kt
- com/vayunmathur/auto/platform/CarLauncherState.kt
- com/vayunmathur/auto/platform/CarMirroredMessage.kt
- com/vayunmathur/auto/platform/CarAppRoles.kt
- com/vayunmathur/auto/platform/CarRouteSync.kt
- com/vayunmathur/auto/platform/CarPresentation.kt
- com/vayunmathur/auto/platform/CarApps.kt
- com/vayunmathur/auto/platform/CallCardPush.kt
- com/vayunmathur/auto/platform/CarTts.kt
- com/vayunmathur/auto/platform/VideoEncoder.kt
- com/vayunmathur/auto/platform/VideoSinkChannel.kt
- com/vayunmathur/auto/platform/AudioSinkChannel.kt
- com/vayunmathur/auto/platform/AudioEvent.kt
- com/vayunmathur/auto/platform/AudioState.kt
- com/vayunmathur/auto/platform/InputChannel.kt
- com/vayunmathur/auto/platform/InputEvent.kt
- com/vayunmathur/auto/platform/SensorChannel.kt
- com/vayunmathur/auto/platform/SensorEvent.kt
- com/vayunmathur/auto/platform/GuidanceChannel.kt
- com/vayunmathur/auto/platform/NavGuidanceMonitor.kt
- com/vayunmathur/auto/platform/NavStatusChannel.kt
- com/vayunmathur/auto/platform/MediaNowPlaying.kt
- com/vayunmathur/auto/platform/MediaPlaybackMonitor.kt — universal active media-session monitor (uses `MEDIA_CONTENT_CONTROL` with a `null` component on MAOS without Notification Access, falling back to `MessageMirrorService` on stock Android) plus Media3 companion controller
- com/vayunmathur/auto/platform/MusicCapture.kt
- com/vayunmathur/auto/platform/MusicCapturePrefs.kt
- com/vayunmathur/auto/platform/MusicCaptureSinkHolder.kt
- com/vayunmathur/auto/platform/MessagingEvent.kt
- com/vayunmathur/auto/platform/MessagingAudio.kt
- com/vayunmathur/auto/platform/MessagingPrefs.kt
- com/vayunmathur/auto/platform/MicPermission.kt
- com/vayunmathur/auto/platform/MicSourceChannel.kt
- com/vayunmathur/auto/platform/PhoneStatusMonitor.kt
- com/vayunmathur/auto/platform/TransportState.kt
- com/vayunmathur/auto/platform/ActiveCallInfo.kt
- com/vayunmathur/auto/platform/MaosRoleStatus.kt
- com/vayunmathur/auto/platform/DeepLinkResolverActivity.kt
- com/vayunmathur/auto/platform/WirelessStartupActivity.kt
- com/vayunmathur/auto/platform/WirelessStartupReceiver.kt
- com/vayunmathur/auto/platform/WirelessSetupCarService.kt
- com/vayunmathur/auto/platform/WirelessSetupSharedService.kt
- com/vayunmathur/auto/platform/BootReceiver.kt
- com/vayunmathur/auto/platform/UsbReceiver.kt
- com/vayunmathur/auto/platform/UsbTPlusReceiver.kt
- com/vayunmathur/auto/platform/WifiBluetoothReceiver.kt
- com/vayunmathur/auto/platform/ConnectivityEventReceiver.kt
- com/vayunmathur/auto/platform/ConnectionResetReceiver.kt
- com/vayunmathur/auto/platform/CarStartupService.kt
- com/vayunmathur/auto/platform/CarSetupService.kt
- com/vayunmathur/auto/platform/CarChimeraService.kt
- com/vayunmathur/auto/platform/CarCompanionDeviceService.kt
- com/vayunmathur/auto/platform/CarSystemUiControllerService.kt
- com/vayunmathur/auto/platform/AppDecorService.kt
### service/ — projection + messaging/music capture
- com/vayunmathur/auto/service/ProjectionService.kt
- com/vayunmathur/auto/service/CarAppHostSession.kt
- com/vayunmathur/auto/service/CarLauncherMessageMirror.kt
- com/vayunmathur/auto/service/CarMessagingAudio.kt
- com/vayunmathur/auto/service/MessagingCarAppService.kt
- com/vayunmathur/auto/service/MusicCaptureService.kt
- com/vayunmathur/auto/service/UnownedServiceLog.kt
### telephony/ — car in-call services
- com/vayunmathur/auto/telephony/CarProjectionInCallService.kt
- com/vayunmathur/auto/telephony/NonCarInCallService.kt
### notifications/ — message mirroring + replies
- com/vayunmathur/auto/notifications/MessageMirrorService.kt
- com/vayunmathur/auto/notifications/MessageMirrorBus.kt
- com/vayunmathur/auto/notifications/MessageReplyRoute.kt
### ui/ — phone-side pairing, dock picker, status, and car launcher
- com/vayunmathur/auto/ui/AutoLoadingScreen.kt — startup `Route.Loading` screen keeping `AutoScreen`'s top app bar inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` over a clean empty body
- com/vayunmathur/auto/ui/AutoScreen.kt
- com/vayunmathur/auto/ui/PairingScreen.kt
- com/vayunmathur/auto/ui/PinnedAppsScreen.kt
- com/vayunmathur/auto/ui/SessionCard.kt
- com/vayunmathur/auto/ui/AudioRow.kt
- com/vayunmathur/auto/ui/MessagingConsentCard.kt
- com/vayunmathur/auto/ui/MicPermissionCard.kt
- com/vayunmathur/auto/ui/MusicCaptureCard.kt
- com/vayunmathur/auto/ui/MusicCaptureGrant.kt
- com/vayunmathur/auto/ui/CarTheme.kt
- com/vayunmathur/auto/ui/LauncherRoot.kt
- com/vayunmathur/auto/ui/LauncherRouteBody.kt
- com/vayunmathur/auto/ui/CarDashboard.kt
- com/vayunmathur/auto/ui/CarDashboardNavCard.kt
- com/vayunmathur/auto/ui/CarCallCard.kt
- com/vayunmathur/auto/ui/CarContactAvatar.kt — deterministic colored contact monogram circle with optional messaging-app source badge
- com/vayunmathur/auto/ui/CarArtworkImage.kt — rounded media artwork tile backed by `CarArtworkLoader` LRU cache and dynamic palette state
- com/vayunmathur/auto/ui/CarMessageCard.kt
- com/vayunmathur/auto/ui/CarMediaCard.kt
- com/vayunmathur/auto/ui/CarMediaSourcePill.kt
- com/vayunmathur/auto/ui/CarMediaAppScreen.kt
- com/vayunmathur/auto/ui/CarMediaBrowsePane.kt
- com/vayunmathur/auto/ui/CarMediaBrowseGridCard.kt
- com/vayunmathur/auto/ui/CarMediaBrowseRow.kt
- com/vayunmathur/auto/ui/CarMediaMiniDock.kt
- com/vayunmathur/auto/ui/CarMediaNowPlayingPane.kt
- com/vayunmathur/auto/ui/CarMediaScrubBar.kt
- com/vayunmathur/auto/ui/CarMediaTransportBar.kt
- com/vayunmathur/auto/ui/CarMediaQueuePanel.kt
- com/vayunmathur/auto/ui/CarPhoneScreen.kt
- com/vayunmathur/auto/ui/CarPhoneFavoritesPane.kt
- com/vayunmathur/auto/ui/CarPhoneContactsPane.kt
- com/vayunmathur/auto/ui/CarPhoneDialpadPane.kt
- com/vayunmathur/auto/ui/LauncherHomeGrid.kt
- com/vayunmathur/auto/ui/LauncherBottomBar.kt
- com/vayunmathur/auto/ui/CarRailWidget.kt
- com/vayunmathur/auto/ui/CarRailStatusCluster.kt
- com/vayunmathur/auto/ui/CarNotificationsScreen.kt
- com/vayunmathur/auto/ui/CarNotificationMessageCard.kt
- com/vayunmathur/auto/ui/CarInCallScreen.kt
- com/vayunmathur/auto/ui/CarInCallActionsBar.kt
- com/vayunmathur/auto/ui/CarInCallKeypadOverlay.kt
- com/vayunmathur/auto/ui/CarMapSurfaceIsland.kt
- com/vayunmathur/auto/ui/AppScreen.kt
- com/vayunmathur/auto/ui/CarAppIcon.kt

## Verify (this module only)
```
./gradlew :auto:compileDevKotlin
./gradlew :auto:lint
./gradlew :auto:checkMetadata
```
