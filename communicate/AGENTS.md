# AGENTS.md — communicate/ (':communicate')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `communicate/` + allowed shared modules. Do not root-scan.

_Install: ./install communicate (dev by default)._
- Gradle: :communicate / dir: communicate/
- Package roots present: ui, data, domain, intents, service, telephony, notifications, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt, Navigation.kt, ui/WearMainActivity.kt
- Deps: :library:network, :library:image, :library:aosp-stubs (compileOnly), :library:wearlink, :library:log, :library:xr, Wear Compose (material + foundation)
- Metadata: metadata_data/communicate.md (present)
- Rust: yes (`communicate_rtc` pure-Rust WebRTC crate in `src/main/rust/`; all three dev-only Signal/MLS crates live in `:communicate-dev`) / screenshotTest: yes

## Overview
**Purpose:** Multi-line messenger + dialer: SIM (SMS/MMS/calls), Google Voice, WhatsApp, Signal and RCS lines unified in one conversation list, with E2EE on the closed-loop lines. Requires internet + telephony permissions.
**Key features:**
- Five lines behind one `CommunicateLine` model: SIM via framework telephony, Google Voice (protojson RPC + SIP-over-WSS), WhatsApp primary client (Noise + Double Ratchet), Signal (pure-Rust `communicate_signal_pq` for PQXDH + Double Ratchet + SPQR + Sender Keys + Sealed Sender + GroupsV2 zkgroup + sans-I/O CDSI SGX DCAP attestation over `:library:network`), RCS (SIP/MSRP + MLS E2EE)
- In-app calling over pure-Rust WebRTC (`communicate_rtc`) for the internet lines isolated inside `service/WebRtcProcessService` (`android:process=":webrtc"`, `SeccompSandbox.installForApp`); framework `InCallService`/`ConnectionService` for SIM + Google Voice telecom integration
- WebRTC process isolation: `WebRtcProcessService` (`android:process=":webrtc"`, `SeccompSandbox.installForApp`) isolates Google Voice, WhatsApp 1:1, Signal 1:1, and Signal Group SFU calling (pure-Rust `communicate_rtc` with `str0m` + `dimpl` DTLS 1.2 + SRTP, RFC 5766/8656 TURN, OS-TLS `TurnTlsProxy` for `turns:` / SFU TLS, X25519 DHE-SRTP + per-frame AES-256-GCM E2EE + MRP for Signal Group SFU, `Camera2VideoSource`, `ScreenShareVideoSource` `MediaProjection`, and hardware `MediaCodec` zero-copy `Surface` rendering; `WebRtcProcessDevDelegate` seam in `src/dev`, no-op in `src/release`). `WebRtcProcessClient` binds strictly lazily on first use (never in `init()` or startup), so `:webrtc` stays 100% cold on startup for non-calling users. Signal protocol and CDSI crypto execute in-process in pure Rust (`communicate_signal_pq`, `#![forbid(unsafe_code)]`, zero C/BoringSSL) with CDSI WebSocket transport routed through `:library:network`
- Android Auto car templates (`service/car/`), assistant send/read intents, voicemail tab with plain ExoPlayer playback
**Architecture / data-flow:** `ui/` tabs + conversation screens → `data/CommunicateRepository*` (per-line splits: `Sim`, `Send`, `Merged` in `src/main`; `Rcs`, `RcsGroup`, `Signal`, `WhatsApp`, `WhatsAppCalls` in `src/dev` over `:communicate-dev`, with no-op counterparts in `src/release`) over the SIM/GV providers; WhatsApp/Signal/RCS data, transports, Room DBs, protos, and Rust crates live in `:communicate-dev` (linked `devImplementation` only). `telephony/` in `src/main` owns SIM/GV framework services; the WA/Signal/RCS sync services and in-app Telecom glue live in `src/dev/telephony/` with their manifest entries in `:communicate-dev`. Shared-code line dispatch goes through the variant seam files (`data/LineRepositorySeam.kt`, `ui/LineUiSeam.kt` plus its one-composable-per-file splits `ui/rememberSignalSignedIn.kt`, `ui/remember{WhatsApp,Signal}Account.kt`, `ui/rememberRcsStatusText.kt`, `ui/rememberDevLineChoices.kt`, `ui/LineSyncEffects.kt`, and `ui/AppTelecomEffects.kt`, each in `src/dev` + `src/release`). There is no `platform/` or `network/` root in this module; don't create those roots here.
**Entry points + reading order:** `Route` (`Loading` / `Messages` / `Dialer` / `CallLogs` / `Accounts` / `Conversation(threadId, …)` / `Call` / registration wizards) → `MainActivity.kt` → `Navigation.kt` → `data/CommunicateViewModel.kt` → `ui/CommunicateLoadingScreen.kt` → `ui/MessagesScreen.kt` → `data/CommunicateRepository.kt`.
**Adaptive / wide-screen layouts:** `TabbedPagerScaffold` moves bottom tabs to a `NavigationRail` on `Expanded` screens. `Route.Messages` (`ListPage` with empty-selection detail placeholder + active-thread highlight in `MessagesListContent`) pairs with `Route.Conversation` / `Route.Accounts` (`ListDetailPage`) in two panes on `Medium` and `Expanded` windows. `DialerContent` and `InAppCallScreen` switch to side-by-side two-pane layouts on `isExpandedWidth() || isCompactHeight()`; `MessagesContent`, `ComposeSmsRow`, `CallLogsContent`, `VoicemailContent`, and `DetailScaffold`-backed screens cap content at `DesktopContentMaxWidth`.

## One APK, two form factors (phone + watch)
This module is the single Communicate APK for phones and watches: same
`applicationId = "com.vayunmathur.communicate"` and signing on both, as
the WearLink handshake requires. The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), plus
touchscreen not-required and
`com.google.android.wearable.standalone=false`; distribution is
sideload/F-Droid, not Play's watch channel, so the APK installs on
phones and watches alike. `ui/FormFactor.kt` reads
`PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the sole
launcher entry) forwards watches to `ui/WearMainActivity` before any
phone state loads; phones get the tab UI. The phone telephony
receivers (`telephony/SmsDeliverReceiver`, `telephony/MmsDeliverReceiver`)
early-return on a watch — a watch has no default-SMS role and receives
its messages over the Watch conduit.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the communicate UI renders in a spatial panel; everywhere else it renders directly, unchanged. The watch routing in `MainActivity.onCreate` runs before any of this, so the watch experience is untouched.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol`; this module's golden-JSON test pins the shared code's wire format.
- Snapshot + watch-state sync: conduit data items (`/communicate/snapshot` phone -> watch, `/communicate/watch-state` watch -> phone)
- Thread pages, new-message/incoming-call alerts, and watch ops with phone verdicts (quick reply, mark-read, voicemail-read, decline-call, delete-thread): conduit messages (see the protocol file for paths and caps)
- **Transport: Watch conduit client** — phone side `data/WearCommunicateSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `communicate`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; snapshots republish on conduit `Connected`. `FormFactor` picks the side at runtime, so only one of the two nodes runs on a given device. The watch keeps ops pending and resends on reconnect.
- **Push triggers:** the publish also runs on the phone Watch app's scheduled sync-trigger intent (`sync/ConduitSyncTriggerReceiver`, exported only under the `CONDUIT` signature permission, awaiting conduit connect and invoking `WearCommunicateSync.syncNowSuspending()` inside `goAsync()` — no UI, no prompt; early-returns on watches). Data arriving while the receiving process is dead lands in the conduit host's persistent store and replays on registration.
- **Open on phone:** the watch request (`/<appId>/open-on-phone` conduit message; camera: `OPEN_ON_PHONE` op) is handled live by the sync message listener when this app is registered, and otherwise the phone conduit host broadcasts `OpenOnPhoneContract.ACTION` (package-addressed, `CONDUIT` signature permission) to `sync/OpenOnPhoneReceiver`, which launches the main activity as a new task — no phone process needs to be running first.

## Watch experience (in this module)
- `ui/WearMainActivity` (a `WearShellActivity`) routes `ui/WearRoute` over the conversation list / thread (paged, cached offline) / quick reply / call log (read-only) / voicemail indicators / phone-only explanation; an incoming-call overlay offers Dismiss and Decline (no answer-on-watch: watch audio routing is not guaranteed) and clears automatically when the call leaves `Incoming`.
- Watch state persists in `data/WearCommunicateStore` (snapshot, thread-page and pending-op JSON files).
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:communicate:metadata` into `metadata_data/photos/communicate/wear/`.
**Gotchas:**
- All three dev-only Rust crates (`communicate_signal`, `communicate_signal_pq`, `communicate_mls`) and their guarded wrappers live in `:communicate-dev` (never call them unguarded and never merge the crates); both release and dev `:communicate` run calling exclusively on the pure-Rust `communicate_rtc` crate (`src/main/rust/`, `str0m` + `dimpl` DTLS-SRTP + TURN + Signal V4 + Signal Group SFU) with zero third-party native WebRTC libraries.
- Protobuf is hand-rolled in `:communicate-dev` (AGP 9 breaks both Wire and protobuf Gradle plugins): its `build.gradle.kts` resolves `protoc` from Maven and runs `GenerateProtoTask` over its `src/main/proto/` (11 Signal/WhatsApp protos) — don't add a proto plugin.
- Never add any third-party native WebRTC dependency; all WebRTC audio/video/TURN/SFU functionality lives in `communicate_rtc`.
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
- com/vayunmathur/communicate/data/CommunicateViewModel.kt — startup and inbox state (`hasLoaded` + parallel local/cached-GV preload for `Route.Loading` → `Route.Messages`, background live GV refresh + merge, async Direct Share publishing)
- com/vayunmathur/communicate/data/ContactNameLookup.kt — single-query batched `ContactsContract.CommonDataKinds.Phone` index shared across thread loaders (falls back to `findContactName` only on query failure), plus `resolveContact` / `findContactLookupUri` (`PhoneLookup` lookup URI resolution) and `isDialablePhoneAddress`
- com/vayunmathur/communicate/data/CommunicateRepository.kt
- com/vayunmathur/communicate/data/CommunicatePrefs.kt — preferences owner for call-blocking settings (`call_blocking_mode`, `last_active_call_blocking_mode`, migrating from legacy boolean keys when unset, plus the individually blocked-number list) and the remembered dialer line selection (`dialer_selected_line`) over `DataStoreUtils`; refreshes the Quick Settings tile when the call-blocking mode changes
- com/vayunmathur/communicate/ui/SettingsScreen.kt — `Route.Settings` settings page (stateful `SettingsScreen` over stateless `SettingsContent`), built only from the shared `SettingsPage` DSL: a single Call blocking dropdown (`Off`, `Block hidden numbers`, `Block non-contacts`), the blocked-number list with unblock, and an add-blocked-number action opening `Route.AddBlockedNumberDialog`; reached from Accounts and from App Info (`OpenSettingsIfRequested` in `CommunicateNavGraph`); numbers can also be blocked from the call-log overflow menu
- com/vayunmathur/communicate/ui/AddBlockedNumberDialog.kt — `Route.AddBlockedNumberDialog` dialog: phone-number field with Block/Cancel; the host in `CommunicateDialogEntries.kt` validates and persists via `CommunicatePrefs`
- com/vayunmathur/communicate/domain/CallBlockingMode.kt — pure call-blocking mode enum (`OFF`, `BLOCK_HIDDEN`, `BLOCK_NON_CONTACTS`), legacy-boolean migration (`fromLegacy`), and Quick Settings tile toggle helper (`toggle`)
- com/vayunmathur/communicate/domain/CallBlocking.kt — pure block decision (`isCallBlocked`: individual blocklist always blocks first; `BLOCK_HIDDEN` blocks hidden/private callers; `BLOCK_NON_CONTACTS` blocks hidden/private callers and dialable numbers not in contacts; non-dialable peers such as Signal ACIs are never treated as unsaved)
- com/vayunmathur/communicate/service/CallBlockingTileService.kt — Quick Settings `TileService` showing the active mode as subtitle (`STATE_ACTIVE` when active, `STATE_INACTIVE` when off) and toggling between off and the remembered `lastActiveMode` (defaulting to `BLOCK_NON_CONTACTS`)
- com/vayunmathur/communicate/domain/CallerLocationLookup.kt — offline caller location & spam-triage number-type lookup (E.164 + national parsing via bundled `libphonenumber` plus in-tree `CountryCallingCodes.kt`, `NanpAreaCodes.kt`, and `IntlAreaCodes.kt`; `unsavedCallNumberOrNull` separates unsaved phone numbers from saved contact names)
- com/vayunmathur/communicate/data/CallerDetailsResolver.kt — device country ISO (`networkCountryIso` → `simCountryIso` → locale → `"US"`) and localized formatting of offline unsaved caller details for `CallHeader`, incoming/ongoing call notifications (`CommunicateInCallService`, `GoogleVoiceCallForegroundService`, `InAppCallForegroundService`), and unsaved `CallLogsContent` rows
- com/vayunmathur/communicate/telephony/CallBlocker.kt — resolves the prefs + contacts lookup for one incoming caller; blocked callers get a silent `ringPlan` (via `RingEnvironmentReader.callerBlocked`) and are rejected by the SIM in-call service, the Google Voice foreground service, and the in-app (WhatsApp/Signal) foreground service
- com/vayunmathur/communicate/data/CommunicateRepositoryMerged.kt — plus per-line splits (`Sim` with `conversations?simple=true` fast path + fallback, `Send` with parallel 5-line merge, `Rcs`, `Signal`, `WhatsApp`)
- com/vayunmathur/communicate/data/SimManager.kt — enumerates active SIM subscriptions (including phone number via API 33+ `SubscriptionManager.getPhoneNumber` with `SubscriptionInfo.number` fallback, and `isOpportunistic`); `simLineChoices` filters out data-only/no-number SIMs when at least one numbered non-opportunistic SIM is active (falling back to non-opportunistic / all SIMs when carriers leave numbers blank), while `activeSims` keeps every active SIM for history labeling
- com/vayunmathur/communicate/data/SecretSealer.kt
- com/vayunmathur/communicate/data/WearCommunicateSync.kt — phone conduit client node; snapshot publish, watch-state receive, thread-page/op handling (pure op runner + `opId` dedup in `data/WearCommunicateOpRunner.kt`); wire protocol `com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol` in `:library:wearlink` (this module's `WearCommunicateProtocolTest` pins the golden JSON)
- com/vayunmathur/communicate/data/WearCommunicateStore.kt — watch-side snapshot/thread-page/pending-op store
- com/vayunmathur/communicate/sync/WearLinkBridge.kt — watch conduit client node; snapshot/pages/alerts in, ops/requests out
### data/googlevoice/ — Voice line (RPC + SIP calls)
- com/vayunmathur/communicate/data/googlevoice/GoogleVoiceClient.kt
- com/vayunmathur/communicate/data/googlevoice/GoogleVoiceSession.kt
- com/vayunmathur/communicate/data/googlevoice/GoogleVoiceThreadCache.kt — local JSON disk cache (`gv-threads-cache.json`) for cached-first GV startup, keyed by `authUser` and cleared on sign-out
- com/vayunmathur/communicate/data/googlevoice/call/SipClient.kt
- com/vayunmathur/communicate/data/googlevoice/call/GoogleVoiceCallManager.kt
### Dev-only lines — in `:communicate-dev` (see its AGENTS.md)
- data/whatsapp, data/signal, data/rcs (transports, Room DBs, E2E) + src/main/proto + all three Rust crates (`communicate_signal`, `communicate_signal_pq`, `communicate_mls`)
- Host-side dev glue in `src/dev`: `data/CommunicateRepository{Rcs,RcsGroup,Signal,WhatsApp,WhatsAppCalls}.kt`, `data/LineRepositorySeam.kt`, `data/rcs/{RcsFileTransfer,RcsFileTransferHttp,RcsOutbox,RcsRepositoryTyping}.kt`, `telephony/{WhatsApp,Signal,Rcs}SyncService` + RCS inbound/telephony glue, `ui/{LineUiSeam,rememberSignalSignedIn,rememberWhatsAppAccount,rememberSignalAccount,rememberRcsStatusText,rememberDevLineChoices,LineSyncEffects,AppTelecomEffects,ConversationRcsExtras,ConversationEncryptionBanner}.kt`; `src/release` carries the no-op seam counterparts (same split files) + `data/RepositoryLineStubs.kt`
- Shared frozen types (`data/SecretSealer.kt`, `data/CommunicateLine.kt`, `data/call/{InAppCall,WebRtcInit,WebRtcProcessContract,WebRtcProcessClient,CommunicateRtcNative,OpusMediaCodec,AndroidVoiceAudioEngine,VideoMediaCodec,Camera2VideoSource,ScreenShareVideoSource,TurnTlsProxy,RtcMediaSession}.kt`) are canonical in `:communicate-dev`; byte-identical copies in `src/release` serve the release variant (Google Voice + host call UI) — keep the copies in sync; the KeyStore alias and `v1:` sealed format are frozen
### telephony/ — framework call/SMS services
- com/vayunmathur/communicate/telephony/CommunicateInCallService.kt
- com/vayunmathur/communicate/telephony/GoogleVoiceConnectionService.kt
- com/vayunmathur/communicate/telephony/SmsDeliverReceiver.kt
- (WhatsApp/Signal/RCS sync services live in `src/dev/telephony/`, declared in `:communicate-dev`'s manifest)
### service/car/ + intents/ + ui/
- com/vayunmathur/communicate/service/car/CommunicateCarAppService.kt, CommunicateCarSession.kt, CommunicateCarAvatars.kt, CommunicateCarThreadListScreen.kt, CommunicateCarConversationScreen.kt, CommunicateCarReplyScreen.kt, CommunicateCarCallScreen.kt — Android Auto `TabTemplate` (`Messages` & `Calls`), circular monogram avatars, `ConversationItem` mark-read/reply hooks, Read Aloud TTS, 1-tap quick replies, and color-accented live call controls + quick-dial favorites
- com/vayunmathur/communicate/intents/SendMessageIntent.kt
- com/vayunmathur/communicate/intents/GetMessagesIntent.kt
- com/vayunmathur/communicate/ui/CommunicateLoadingScreen.kt — startup `Route.Loading` chrome inside `TabbedPagerScaffold` (`loadingRoute = Route.Loading`, Messages top bar + Accounts action + compose FAB, `isRefreshing = true`, no empty state)
- com/vayunmathur/communicate/ui/MessagesScreen.kt
- com/vayunmathur/communicate/ui/ConversationScreen.kt — thread view; tapping a 1:1 contact's name in `ui/ConversationTopBar.kt` opens the contact via `ui/ContactIntents.kt` using generic Android contacts intents (`Intent.ACTION_VIEW` with the `ContactsContract.Contacts` lookup URI, falling back to `SHOW_OR_CREATE_CONTACT` for unsaved dialable numbers, no package pinned)
- com/vayunmathur/communicate/ui/DialerScreen.kt — dialer tab shell; persists and restores the selected outgoing line via `CommunicatePrefs` (`dialer_selected_line`) and places SIM calls with the subscription's resolved Telecom `PhoneAccountHandle` (`CommunicateRepositoryHelper.kt`)
### Watch experience (ui/ + data/ + sync/)
- com/vayunmathur/communicate/ui/WearMainActivity.kt — watch entry (WearShellActivity, exported=false; reached only via MainActivity's watch routing)
- com/vayunmathur/communicate/ui/WearRoute.kt, WearConversationListScreen.kt, WearThreadScreen.kt, WearReplyScreen.kt, WearCallLogScreen.kt, WearVoicemailScreen.kt, WearIncomingCallScreen.kt, WearPhoneOnlyScreen.kt
- com/vayunmathur/communicate/ui/FormFactor.kt — watch detection (`FEATURE_WATCH`)

## Screenshot coverage + dialog routes
Dialogs are `Route` destinations (`NewMessageDialog`, `DeleteConversationDialog`, `DeleteCallLogDialog`, `PollComposerDialog`, `AddBlockedNumberDialog` — `DialogPage()` entries in `ui/CommunicateDialogEntries.kt`, selection in route args, results via `RESULT_*` keys), never `pendingDelete`/`show…` state in a screen. Each has a capture in `src/screenshotTest` named `<n>-<route-key>`; the fatal `RouteScreenshotCoverage` lint enforces route→capture mapping, with session/WebView/call-bound routes exempted per route in `Route.kt`. Remaining embedded dialog: `VoicemailContent`'s delete confirm (`VoicemailScreen` is unrouted today). Convention: `docs/screenshot-coverage.md`.

## Verify (this module only)
```
./gradlew :communicate:compileDevKotlin
./gradlew :communicate:lint
./gradlew :communicate:lintVitalRelease
./gradlew :communicate:testDevUnitTest
./gradlew :communicate:checkMetadata
```
