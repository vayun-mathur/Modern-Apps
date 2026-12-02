# AGENTS.md — communicate/ (':communicate')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `communicate/` + allowed shared modules. Do not root-scan.

_Install: ./install communicate (dev by default)._
- Gradle: :communicate / dir: communicate/
- Package roots present: ui, data, domain, intents, service, telephony, notifications
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:network, :library:image, :library:room, :library:aosp-stubs (compileOnly), :library:wearlink
- Metadata: metadata_data/communicate.md (present)
- Rust: no (both crates live in `:communicate-dev`) / screenshotTest: yes

## Overview
**Purpose:** Multi-line messenger + dialer: SIM (SMS/MMS/calls), Google Voice, WhatsApp, Signal and RCS lines unified in one conversation list, with E2EE on the closed-loop lines. Requires internet + telephony permissions.
**Key features:**
- Five lines behind one `CommunicateLine` model: SIM via framework telephony, Google Voice (protojson RPC + SIP-over-WSS), WhatsApp primary client (Noise + Double Ratchet), Signal (libsignal + Rust protocol), RCS (SIP/MSRP + MLS E2EE)
- In-app calling over WebRTC/RingRTC for the internet lines; framework `InCallService`/`ConnectionService` for SIM + Google Voice telecom integration
- Android Auto car templates (`service/car/`), assistant send/read intents, voicemail tab with plain ExoPlayer playback
**Architecture / data-flow:** `ui/` tabs + conversation screens → `data/CommunicateRepository*` (per-line splits: `Sim`, `Send`, `Merged` in `src/main`; `Rcs`, `RcsGroup`, `Signal`, `WhatsApp`, `WhatsAppCalls` in `src/dev` over `:communicate-dev`, with no-op counterparts in `src/release`) over the SIM/GV providers; WhatsApp/Signal/RCS data, transports, Room DBs, protos, and Rust crates live in `:communicate-dev` (linked `devImplementation` only). `telephony/` in `src/main` owns SIM/GV framework services; the WA/Signal/RCS sync services and in-app Telecom glue live in `src/dev/telephony/` with their manifest entries in `:communicate-dev`. Shared-code line dispatch goes through the variant seam files (`data/LineRepositorySeam.kt`, `ui/LineUiSeam.kt` plus its one-composable-per-file splits `ui/rememberSignalSignedIn.kt`, `ui/remember{WhatsApp,Signal}Account.kt`, `ui/rememberRcsStatusText.kt`, `ui/rememberDevLineChoices.kt`, `ui/LineSyncEffects.kt`, and `ui/AppTelecomEffects.kt`, each in `src/dev` + `src/release`). There is no `platform/` or `network/` root in this module; don't create those roots here.
**Entry points + reading order:** `Route` (`Messages` / `Dialer` / `CallLogs` / `Accounts` / `Conversation(threadId, …)` / `Call` / registration wizards) → `MainActivity.kt` → `Navigation.kt` → `ui/MessagesScreen.kt` → `data/CommunicateRepository.kt`.
**Gotchas:**
- Both Rust crates (`communicate_signal`, `communicate_mls`) and their guarded wrappers live in `:communicate-dev`; never call them unguarded and never merge the crates (own dependency trees).
- Protobuf is hand-rolled in `:communicate-dev` (AGP 9 breaks both Wire and protobuf Gradle plugins): its `build.gradle.kts` resolves `protoc` from Maven and runs `GenerateProtoTask` over its `src/main/proto/` (11 Signal/WhatsApp protos) — don't add a proto plugin.
- RingRTC is the ONLY WebRTC distribution allowed on the classpath (it bundles `org.webrtc` and binds it via JNI names); never add another WebRTC dep. libsignal desktop natives (`*.dylib`/`*.dll`) and `libsignal_jni_testing.so` are stripped in packaging — keep those excludes.
- `:library:aosp-stubs` is `compileOnly` only (framework `@SystemApi` RCS/backup transport stubs) — it must never be packaged.
- Registration wizards are route sub-stacks (`Route.WhatsAppRegistration`, `Route.SignalRegistration`) carrying cc/number in arguments; reaching `Done` replaces the sub-stack — keep step state in route args, not in held selection state.
- Car code (`service/car/`) is the only car-app-library consumer here; phone UI, sync services and crypto paths must stay car-free.

## Key files
### Root — entry + navigation
- com/vayunmathur/communicate/MainActivity.kt
- com/vayunmathur/communicate/Navigation.kt
- com/vayunmathur/communicate/Route.kt
### data/ — unified repository (per-line splits)
- com/vayunmathur/communicate/data/CommunicateModels.kt
- com/vayunmathur/communicate/data/CommunicateRepository.kt
- com/vayunmathur/communicate/data/CommunicateRepositoryMerged.kt — plus per-line splits (`Sim`, `Send`, `Rcs`, `Signal`, `WhatsApp`)
- com/vayunmathur/communicate/data/SimManager.kt
- com/vayunmathur/communicate/data/SecretSealer.kt
- com/vayunmathur/communicate/data/WearCommunicateSync.kt — phone side of the wear companion; wire protocol `com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol` in `:library:wearlink` (shared with `:communicate-wear`; each side's `WearCommunicateProtocolTest` pins the same golden JSON)
### data/googlevoice/ — Voice line (RPC + SIP calls)
- com/vayunmathur/communicate/data/googlevoice/GoogleVoiceClient.kt
- com/vayunmathur/communicate/data/googlevoice/GoogleVoiceSession.kt
- com/vayunmathur/communicate/data/googlevoice/call/SipClient.kt
- com/vayunmathur/communicate/data/googlevoice/call/GoogleVoiceCallManager.kt
### Dev-only lines — in `:communicate-dev` (see its AGENTS.md)
- data/whatsapp, data/signal, data/rcs (transports, Room DBs, E2E) + src/main/proto + both Rust crates
- Host-side dev glue in `src/dev`: `data/CommunicateRepository{Rcs,RcsGroup,Signal,WhatsApp,WhatsAppCalls}.kt`, `data/LineRepositorySeam.kt`, `data/rcs/{RcsFileTransfer,RcsFileTransferHttp,RcsOutbox,RcsRepositoryTyping}.kt`, `telephony/{WhatsApp,Signal,Rcs}SyncService` + RCS inbound/telephony glue, `ui/{LineUiSeam,rememberSignalSignedIn,rememberWhatsAppAccount,rememberSignalAccount,rememberRcsStatusText,rememberDevLineChoices,LineSyncEffects,AppTelecomEffects,ConversationRcsExtras,ConversationEncryptionBanner}.kt`; `src/release` carries the no-op seam counterparts (same split files) + `data/RepositoryLineStubs.kt`
- Shared frozen types (`data/SecretSealer.kt`, `data/CommunicateLine.kt`, `data/call/{InAppCall,WebRtcInit}.kt`) are canonical in `:communicate-dev`; byte-identical copies in `src/release` serve the release variant (Google Voice + host call UI) — keep the copies in sync; the KeyStore alias and `v1:` sealed format are frozen
### telephony/ — framework call/SMS services
- com/vayunmathur/communicate/telephony/CommunicateInCallService.kt
- com/vayunmathur/communicate/telephony/GoogleVoiceConnectionService.kt
- com/vayunmathur/communicate/telephony/SmsDeliverReceiver.kt
- (WhatsApp/Signal/RCS sync services live in `src/dev/telephony/`, declared in `:communicate-dev`'s manifest)
### service/car/ + intents/ + ui/
- com/vayunmathur/communicate/service/car/CommunicateCarAppService.kt
- com/vayunmathur/communicate/intents/SendMessageIntent.kt
- com/vayunmathur/communicate/intents/GetMessagesIntent.kt
- com/vayunmathur/communicate/ui/MessagesScreen.kt
- com/vayunmathur/communicate/ui/ConversationScreen.kt
- com/vayunmathur/communicate/ui/DialerScreen.kt

## Screenshot coverage + dialog routes
Dialogs are `Route` destinations (`NewMessageDialog`, `DeleteConversationDialog`, `DeleteCallLogDialog`, `PollComposerDialog` — `DialogPage()` entries in `ui/CommunicateDialogEntries.kt`, selection in route args, results via `RESULT_*` keys), never `pendingDelete`/`show…` state in a screen. Each has a capture in `src/screenshotTest` named `<n>-<route-key>`; the fatal `RouteScreenshotCoverage` lint enforces route→capture mapping, with session/WebView/call-bound routes exempted per route in `Route.kt`. Remaining embedded dialog: `VoicemailContent`'s delete confirm (`VoicemailScreen` is unrouted today). Convention: `docs/screenshot-coverage.md`.

## Verify (this module only)
```
./gradlew :communicate:compileDevKotlin
./gradlew :communicate:lint
./gradlew :communicate:checkMetadata
```
