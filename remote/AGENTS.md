# AGENTS.md — remote/ (':remote')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `remote/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> remote (release by default)._
- Gradle: :remote / dir: remote/
- Package roots present: ui, data, domain, platform, network, intents, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Dialog routes: `Route.PairDialog`, `Route.ManualAddDialog`, `Route.KeyboardDialog`, `Route.AppsDialog`, `Route.ForgetDeviceDialog` are `DialogPage()` entries in `Navigation.kt` rendering stateless dialogs from `ui/dialogs/`
- Deps: :library:log, DataStore Preferences
- Metadata: metadata_data/remote.md (present)
- Form factor: phone only
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Phone-only 100% local LAN remote control for Google TV / Android TV devices using the Android TV Remote Protocol v2 (`_androidtvremote2._tcp`). No cloud, no accounts, no Play Services.
**Key features:**
- NSD discovery on `_androidtvremote2._tcp.` with API 37+ `ACCESS_LOCAL_NETWORK` permission gate (`domain/LocalNetworkAccess`), plus manual IP/port entry (`Route.ManualAddDialog`)
- Mutual TLS pairing on port 6467 (`network/AndroidTvPairingClient`, `domain/PairingProtocol`): persistent pure-JVM RSA-2048 self-signed X.509 v3 client certificate (`network/ClientIdentity`), Polo SHA-256 unsigned-modulus/exponent 6-character hex PIN verification, and per-TV SHA-256 certificate pinning
- Pinned mTLS remote control on port 6466 (`network/AndroidTvRemoteClient`, `domain/RemoteProtocol`): `RemoteConfigure`/`RemoteSetActive` feature negotiation, automatic `RemotePingRequest` keepalive replies, D-pad + swipe touchpad navigation, volume/mute with live TV volume readout, playback & channel controls, power/HDMI/captions/settings keys, hardware phone volume-button interception (`MainActivity.dispatchKeyEvent`), IME batch-edit text input with ASCII keycode fallback, quick app launching (`RemoteAppLinkLaunchRequest`), and Quick Settings tile (`service/RemoteTileService`)
**Architecture / data-flow:** `MainActivity` intercepts hardware volume keys when connected, validates launch intents via `intents/LaunchIntentContract`, and hosts `Navigation`. `Navigation` starts on `Route.Loading` (`RemoteLoadingScreen`) via `rememberLoadingNavBackStack` until `RemoteViewModel.hasLoaded` flips true after `RemotePrefs.readStartupSnapshot()`, then resolves to `Route.DeviceList`. `platform/RemoteViewModel` coordinates `data/RemotePrefs` (sole DataStore owner) and `network/Networking` (sole public networking entry point).
**Entry points + reading order:** `Route.kt` → `MainActivity.kt` → `Navigation.kt` → `platform/RemoteViewModel.kt` → `network/Networking.kt` → `domain/PairingProtocol.kt` + `domain/RemoteProtocol.kt`.
**Gotchas:**
- `android:allowBackup="false"` and exclude-all `data_extraction_rules.xml`: the client RSA private key, pinned TV certificate fingerprints, and LAN addresses are never exported
- Pairing runs on `remotePort + 1` (6467 for default 6466); `PairingProtocol.computeSecret` strips the leading `0x00` sign byte from `BigInteger.toByteArray()` before SHA-256
- Certificate pinning on port 6466 surfaces `ConnectionStatus.CERT_MISMATCH` if a paired TV rotates its certificate so the user can explicitly re-pair

## Key files
### Root — entry + navigation
- com/vayunmathur/remote/MainActivity.kt
- com/vayunmathur/remote/Navigation.kt
- com/vayunmathur/remote/Route.kt
### domain/ — pure protocol & models (no Android)
- com/vayunmathur/remote/domain/ProtoWire.kt — protobuf wire encoder/decoder + varint stream framing
- com/vayunmathur/remote/domain/PairingProtocol.kt — port-6467 pairing protobufs + Polo SHA-256 secret derivation
- com/vayunmathur/remote/domain/RemoteProtocol.kt — port-6466 remote protobufs, `TvKeyCode`, `TvQuickApps`
- com/vayunmathur/remote/domain/RemoteDevice.kt — device, session, volume, IME, and pairing models
- com/vayunmathur/remote/domain/LocalNetworkAccess.kt — API 37 `ACCESS_LOCAL_NETWORK` gate + `ResolveGate`
- com/vayunmathur/remote/domain/HostValidation.kt — host/port validation + `ReconnectPolicy`
### data/ — preferences
- com/vayunmathur/remote/data/RemotePrefs.kt — sole DataStore owner (saved TVs, input mode, hardware volume toggle, persistent client identity)
### network/ — NSD + mTLS pairing & remote
- com/vayunmathur/remote/network/Networking.kt — single public networking entry point
- com/vayunmathur/remote/network/ClientIdentity.kt — pure-JVM RSA-2048 X.509 v3 DER cert + pinned/pairing TrustManagers
- com/vayunmathur/remote/network/AndroidTvPairingClient.kt — port-6467 pairing handshake
- com/vayunmathur/remote/network/AndroidTvRemoteClient.kt — port-6466 mTLS remote session
### platform/ + intents/ + service/
- com/vayunmathur/remote/platform/RemoteUiContract.kt
- com/vayunmathur/remote/platform/RemoteViewModel.kt
- com/vayunmathur/remote/intents/LaunchIntentContract.kt
- com/vayunmathur/remote/service/RemoteTileService.kt
### ui/ — phone screens & dialogs
- com/vayunmathur/remote/ui/NavigationEntries.kt
- com/vayunmathur/remote/ui/RemoteLoadingScreen.kt
- com/vayunmathur/remote/ui/DeviceListScreen.kt
- com/vayunmathur/remote/ui/RemoteScreen.kt
- com/vayunmathur/remote/ui/RemoteStatusCard.kt
- com/vayunmathur/remote/ui/RemoteActionBar.kt
- com/vayunmathur/remote/ui/DpadControl.kt
- com/vayunmathur/remote/ui/TouchpadControl.kt
- com/vayunmathur/remote/ui/MediaControlsSection.kt
- com/vayunmathur/remote/ui/dialogs/PairTvDialog.kt, ManualAddDialog.kt, KeyboardDialog.kt, AppsDialog.kt, ForgetDeviceDialog.kt

## Verify (this module only)
```
./gradlew :remote:compileDevKotlin :remote:testDevUnitTest :remote:lint :remote:lintVitalRelease -PformFactor=phone
./gradlew :remote:metadata -PformFactor=phone
./check remote
```
