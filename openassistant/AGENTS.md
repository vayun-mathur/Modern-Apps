# AGENTS.md — openassistant/ (':openassistant')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `openassistant/` + allowed shared modules. Do not root-scan.

_Install: ./install openassistant (dev by default)._
- Gradle: :openassistant / dir: openassistant/
- Package roots present: ui, data, domain, platform, network, intents, service, sync, util
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt, Navigation.kt, ui/WearMainActivity.kt
- Deps: :library:room, :library:image, :library:ml, :library:downloadservice, :library:wearlink, :library:log, :library:xr, Wear Compose material, androidx.a2ui (model + engine), androidx.car.app
- Metadata: metadata_data/openassistant.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** A simple open-source local AI app — Gemma 4 E2B runs fully on device (~3.5GB RAM when active). Internet only for initial asset downloads.
**Key features:**
- Multiple chats with streaming responses and markdown rendering, persisted in Room
- Multimodal input: photo upload and audio recording, read by Gemma 4's vision and audio towers
- Tool calling into other Modern Apps over local IPC, with JSON-schema validation
- A model-managed memory plus optional additional user instructions appended on top of the locked built-in system prompt; can be set as the device's default digital assistant (Assist API + voice interaction service)
- Optional DSP wake word ("Hey Assistant", SoundTrigger via the voice-interaction service + `OpenAssistantHotwordDetectionService` verification), opt-in in Settings; availability (enrolled/unsupported/no DSP) is reported honestly from the framework callback, and a detection opens the chat already recording. Detector creation requires `MANAGE_HOTWORD_DETECTION` (`internal|preinstalled`), so it only succeeds when the app is preinstalled in the system image — MAOS ships it as a priv-app with that permission allowlisted; other installs honestly report `PERMISSION_DENIED`. While the detector reports `NEEDS_ENROLLMENT`, Settings shows an Enroll action opening `ui/KeyphraseEnrollmentActivity` (3 spoken takes, 16 kHz PCM), which stores a `KeyphraseSoundModel` (keyphrase id 101, en-US) via the voice-interaction service's `KeyphraseModelManager` (`WakeWordController.enrollKeyphrase`); that store requires `MANAGE_VOICE_KEYPHRASES` (`signature|privileged`) held by the active assistant, which on MAOS needs its own priv-app allowlist entry. The app deliberately does not declare itself a framework keyphrase enrollment application: `KeyphraseEnrollmentInfo` only recognises one whose `<application>` `android:permission` is `MANAGE_VOICE_KEYPHRASES`, and that application-level guard would also lock the launcher entry and every exported component without its own permission behind a permission their callers do not hold
- Generative UI: replies can carry an A2UI block (cards, forms, buttons) rendered natively; button events come back to the model as user turns
**Architecture / data-flow:** `ui/LiteRTChatUi` → `platform/AssistantViewModel` → `data/OpenAssistantRepository` (Room) + `util/InferenceService` → `platform/MamlChatEngine` (Gemma 4 on `:library:ml`'s `Gemma4Handle`; own tool loop, max 6 rounds; strips `<|thought>...<thought|>` blocks alongside tool markup, automatically retries blank, non-finite, or degenerate `<unusedN>` turns cleanly without the baked prefix or `int8_dot`, and attaches compact non-PII decode diagnostics to unrecoverable empty-reply errors) with `platform/AssistantTools` (explicit registry over `domain/AssistantToolSpecs`) dispatching IPC tool calls. Turns for different conversations run concurrently in the service (`domain/TurnGate`, max 3 active, same conversation serialised); the engine lock covers model calls only, never tool execution, and streamed replies flow through the bounded `domain/ReplyStreamBuffer` to the DB writer. Pure logic (tool-call parsing/markup stripping, tool loop, WAV decode, history fitting) lives in `domain/` with unit tests. `onCreateBeforeContent` only wires the `IntentLauncher` and picks up Assist-API screen context; `Content()` gates on the initial model download before `Navigation` mounts, and `Navigation` starts on `Route.Loading` (`rememberLoadingNavBackStack` + `LoadingPage()`, rendered by `ui/OpenAssistantLoadingScreen`) until `AssistantViewModel.hasLoaded` flips true after initial Room conversations and memories emissions (even when empty), then resolves to `Route.ConversationPage(0)`.
**Entry points + reading order:** `Route` (`Loading` / `ConversationPage(id)` / `SettingsPage`) → `MainActivity.kt` → `Navigation.kt` → `ui/OpenAssistantLoadingScreen.kt` → `ui/LiteRTChatUi.kt` → `platform/AssistantViewModel.kt` → `util/InferenceService.kt` → `platform/MamlChatEngine.kt` → `data/OpenAssistantRepository.kt`.

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps the `InitialModelDownloadChecker`/`Navigation` host in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the openassistant UI renders in a spatial panel; everywhere else it renders directly, unchanged. The watch routing in `MainActivity.onCreate` runs before any of this, so the watch experience is untouched.

## One APK, two form factors (phone + watch)
This module is the single OpenAssistant APK for phones and watches: same `applicationId = "com.vayunmathur.openassistant"` and signing on both. The manifest deliberately declares no `android.hardware.type.watch` feature (required=true would block phones; required=false is disallowed for this feature) and carries `com.google.android.wearable.standalone=false`; distribution is sideload/F-Droid, not Play's watch channel, so the APK installs on phones and watches alike (the `armeabi-v7a` ABI filter in `build.gradle.kts` makes it installable on the 32-bit Pixel Watch; the watch experience never loads the Gemma engine). `platform/FormFactor.kt` reads `PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the sole launcher entry) forwards watches to `ui/WearMainActivity` before any phone state (ViewModel, model download gate, phone wear sync) is touched; phones get the chat UI.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.openassistant.WearAssistantProtocol`; the golden-JSON tests in this module (`sync/WearAssistantProtocolTest`) pin the shared code's wire format.
- Query: conduit message (`/openassistant/query`, watch -> phone) carrying the transcribed text with a correlation id
- Answer: conduit message (`/openassistant/answer`, phone -> watch) carrying the finished answer text (or an error) for that id
- **Transport: Watch conduit client** — phone side `sync/WearAssistantSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `openassistant`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle. Phone side: `sync/WearAssistantSync` runs each query through `util/InferenceService`'s `wear_query` entry (additive boolean extra with a `ResultReceiver` and no schema), which queues an `InferenceJob.Wear` executed by `service/WearInferenceRunner` — the tool-enabled `MamlChatEngine.chat` loop with no history and nothing persisted; a `ChatResult.Pending` (WRITE_CONFIRM awaiting on-phone confirmation) is reported to the watch as needing phone confirmation, never executed from the watch. Watch side state is in-memory only in `data/WearAssistantStore` (no offline copy: nothing is answerable without the phone).

## Android Auto (voice-only)
- `service/car/OpenAssistantCarAppService` (`androidx.car.app.CarAppService`, category `androidx.car.app.category.POI`, `@xml/automotive_app_desc`) exposes a strictly voice-only Android Auto surface discoverable by both stock Android Auto and `:auto`.
- `service/car/OpenAssistantCarSession` owns a lifecycle-bound `service/car/CarVoiceController` (with `service/car/CarVoiceAudio` for `USAGE_ASSISTANT` / `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` audio focus, `SpeechRecognizer` input, and `TextToSpeech` output, plus `service/car/CarVoiceInference` dispatching `car_voice_query` turns to `util/InferenceService` / `service/WearInferenceRunner` with `CAR_VOICE_SYSTEM_HINT` and safe `WRITE_CONFIRM` refusal while driving).
- `service/car/OpenAssistantCarScreen` renders a minimal `MessageTemplate` showing ONLY driving-safe voice state (`Tap to speak`, `Listening…`, `Thinking…`, `Speaking…`, `Microphone permission needed`, `Model not downloaded`, `Couldn't complete request`) and a single primary `Speak` / `Stop` / `Allow microphone` action — zero transcripts, chat history, or answer text on the car display. Auto-starts listening once on screen open when `RECORD_AUDIO` is granted and Gemma 4 files are downloaded.
- Pure state reducer (`reduceCarVoiceState`) and spoken-TTS formatter (`formatForCarTts`, stripping markdown, URLs, citations, code fences, thoughts, and A2UI blocks) live in `domain/CarVoiceState.kt`.

## Watch experience (in this module)
- `ui/WearMainActivity` (a `WearShellActivity`, `exported=false`, entered only via `MainActivity`'s watch routing) gates on `RECORD_AUDIO` upfront via `WearPermissionsGate`, then routes `ui/WearRoute` over exactly one screen, `ui/WearAssistantScreen`: audio in, spoken answer out, no typing surface. The flow is the pure state machine in `domain/WearQueryState.kt` (Idle → Listening → Thinking → Speaking → Idle, every failure in `Failed` with an already-arrived answer kept readable). Mic input is the system speech recognizer via `platform/WearVoiceInput` (on-device recognizer preferred on API 31+; availability checked with `SpeechRecognizer.isRecognitionAvailable`, creation failure surfaces an honest unavailable state — when the repo `speech` app is the device recognition service its offline Whisper backs this surface). Answers are spoken by the system text-to-speech via `platform/WearVoiceOutput` (init/voice availability checked; an unready engine fails the speaking state honestly and the answer stays captioned on screen; tapping while speaking stops it). With no phone reachable the screen says so and send failures land in `Failed`, never queued as asked.
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:openassistant:metadata` into `metadata_data/photos/openassistant/wear/`.
**Gotchas:**
- Chat UI files are `LiteRT*` in `ui/`; device tools and tool intents are in `platform/`, `JsonSchemaValidator` is in `domain/`; the engine entry is `platform/MamlChatEngine`
- `MainActivity.intentLauncher` / `intentLauncherOrNull` is a nullable `@Volatile` static initialized in `onCreateBeforeContent` and cleared in `onDestroy` when still current; `launchIntent`/`launchIntentU` throw `LauncherUnavailableException` when null so headless runs (Wear/Car/background) return a friendly prompt to open OpenAssistant on the phone instead of crashing
- `StubRecognitionService` is a placeholder voice-recognition hook, not a real recognizer
- Tool names are snake_case (`get_notes`, `add_to_memory`, `translate_text`), matching what LiteRT-LM exposed; the system prompt references them. Add a tool in `domain/AssistantToolSpecs.kt` AND `platform/AssistantTools.kt` (an init check fails if they disagree)
- Model files live in `getExternalFilesDir(null)/gemma4/` (text, embed, head, vision, audio, tokenizer); the vision/audio towers load lazily and unload after 3 idle minutes
- Photo attachments: Send in `ui/LiteRTChatUi` awaits the picker copy jobs before dispatching, so the photos shown in the composer are the files bound to the sent `Message.imagePaths` and the inference request. Stored image paths ride `HistoryTurn.imagePaths` through `domain/HistoryFit` (oldest turns drop whole when the history no longer fits) and are re-encoded by the vision tower on each turn, so a photo stays visible to the model on later turns
- `util/` is NOT a closed package root — don't add more files there (it holds only `InferenceService` + its `MessageStore`); assistant surfaces are in `service/`
- A2UI: the model writes only ```` ```a2ui {"components":[...],"data":{...}} ```` and `domain/A2uiEnvelope` adds the protocol envelope. Surface id is `m<messageId>`; the block is stored in `Message.a2ui` (DB v4) and replayed by `platform/A2uiController.sync`. androidx.a2ui ships no renderer — `ui/A2uiSurfaceView` is ours. Add a component in `platform/AssistantCatalog` (schema + prompt line together) AND the `when` in `A2uiSurfaceView`
- `AssistantCatalog.PROMPT_SECTION` is appended to every system prompt, so changing it (or the catalog) invalidates the baked `gemma4_prefix.kv`: still correct, but first turns prefill until it is rebaked with `bake_gemma4_prefix`
- The system header (default prompt + A2UI section + all tool declarations) is prepared at InferenceService pre-warm by `MamlChatEngine.preparePrefix` (baked `gemma4_prefix.kv` when it loads, else a one-token warm prefill into the KV cache), so a cold first send reuses the header instead of prefilling it; the baked file ships in the `ModelUrls` download set (baked from the checked-in `scripts/ml/gemma4_prefix.txt` with `bake_gemma4_prefix`, uploaded via `scripts/ml/upload_gemma4.py`), and `domain/PromptBudgetTest` pins both its total size and the bake input's byte-identity with the runtime header (a drift there means rebake before shipping, or the digest check rejects the cache on every device); multimodal turns keep their leading text segment (header + history head) in the KV cache across turns (`Gemma4Handle.cachedLeadingIds`), so only the first soft part onward is re-fed — keep prompt/tool-description edits within that budget. Per-turn TTFT marks (`domain/TtftTiming`) are status-logged by both the engine and the service, and the reply writer flushes the first chunk immediately (later chunks keep the 100 ms cadence)
- Kept photos are vision-encoded once and cached in the engine (LRU, 4 images ≈ 7 MB of soft tokens, keyed by path+size+mtime); an encode walks the accepted soft-token budgets down from the reference default before a photo is dropped, and a drop is logged — a dropped photo otherwise reads exactly like no photo was sent. The shared `AssistantTools` render-UI stash is consumed by whichever turn finishes next, so concurrent turns should not both rely on it in the same instant

## Key files
### Root — entry + navigation
- com/vayunmathur/openassistant/MainActivity.kt — launcher entry, watch routing, assist screen-context, model download gate
- com/vayunmathur/openassistant/Route.kt — `Route` (`Loading` / `ConversationPage(id)` / `SettingsPage`)
- com/vayunmathur/openassistant/Navigation.kt — `rememberLoadingNavBackStack` + `MainNavigation` host
### service/ — system assistant surfaces
- com/vayunmathur/openassistant/service/OpenAssistantSession.kt — Assist API screen-text capture
- com/vayunmathur/openassistant/service/OpenAssistantSessionService.kt
- com/vayunmathur/openassistant/service/OpenAssistantVoiceInteractionService.kt
- com/vayunmathur/openassistant/service/OpenAssistantHotwordDetectionService.kt — confirms DSP wake-word detections for the platform
- com/vayunmathur/openassistant/service/WakeWordController.kt — owns the SoundTrigger detector lifecycle from the Settings opt-in (`OpenAssistantPrefs` keys `wake_word_enabled`/`wake_word_state`), plus keyphrase enrollment/un-enrollment through the voice-interaction service's `KeyphraseModelManager`; the hidden hotword APIs compile against `:library:aosp-stubs`
- com/vayunmathur/openassistant/service/KeyphraseEnrollment.kt — enrolled-model constants (keyphrase id 101, en-US) + `KeyphraseSoundModel` construction for the current user
- com/vayunmathur/openassistant/ui/KeyphraseEnrollmentActivity.kt — voice enrollment screen (3 recorded takes → `WakeWordController.enrollKeyphrase`), opened from Settings while the detector needs enrollment
- com/vayunmathur/openassistant/domain/EnrollmentModelData.kt — deterministic length-prefixed PCM blob stored as the sound-model data (unit-tested)
- com/vayunmathur/openassistant/service/StubRecognitionService.kt — placeholder recognizer hook
### network/ — web tools
- com/vayunmathur/openassistant/network/AssistantWebTools.kt — the app's networking entry point for web tools: `web_search` calls `GET /api/search` (`type=text`) and dedicated `GET /api/search/news` (`kind="news"`, falling back to `/api/search?type=news` only on HTTP 404) through `NetworkClient` (OS-enforced `network_security_config.xml` allows only first-party `api.maproj.org` and `data.maproj.org` pinned to `TrustTier.FIRST_PARTY`), automatically supplements sparse `type=text` responses (<3 hits) with deduplicated news hits, reshapes results on device into {title,url,snippet} hits (n<=10), formats compact `[n] Title — domain` + `source:n` + snippet entries (keeping full URLs host-side in `lastResults()` / `citationUrls()`), and appends a sliding-window-visible `[[1]](source:1)` inline citation hint (no A2UI search-results card wall); `web_read`/`web_read_result` validate the target URL locally via `WebReadUrlPolicy` and call `GET https://api.maproj.org/api/search/read?url=...` through `NetworkClient` (first-party TLS, server-side SSRF/redirect/size enforcement and HTML-to-text extraction returning `{url, title, text, truncated}`), paging extracted text at 6000-char slices with an inline `[[n]](source:n)` citation reminder footer. Extracts are cached process-wide (LRU, 4 pages × 24k chars) so paging or re-reading a page fetches once. Tool failures are typed `Error: ...` strings, never silent empties
### data/ — chats, prefs + repository
- com/vayunmathur/openassistant/data/Database.kt — `DB_NAME` (`passwords-db`) + `openAssistantDbConfigs` for the backup agent
- com/vayunmathur/openassistant/data/OpenAssistantPrefs.kt — single DataStore preferences owner (corruption recovery via `DataStoreUtils`, optional additional user instructions read/write/reset appended to the locked built-in prompt with legacy full-prompt normalization, legacy key cleanup)
- com/vayunmathur/openassistant/data/OpenAssistantRepository.kt
### intents/ — validated exported IPC contracts
- com/vayunmathur/openassistant/intents/AssistantEntryContract.kt — validated in-process Assist handoff contract for exported `MainActivity` (per-process token prevents external `assist_screen_text` injection; defensive extra parsing and length capping)
- com/vayunmathur/openassistant/intents/InferenceRequestContract.kt — defensive extra parser for exported `InferenceService` (`RECEIVER`, conversation, wear query, car voice query, and schema extras)
### ui/ — loading, chat + settings
- com/vayunmathur/openassistant/ui/OpenAssistantLoadingScreen.kt — stateless startup loading screen for `Route.Loading` (adaptive drawer, top app bar with drawer button and settings action, disabled composer bar, scaffold refresh indicator, clean empty body)
- com/vayunmathur/openassistant/ui/LiteRTChatUi.kt
- com/vayunmathur/openassistant/ui/LiteRTChatScreen.kt — chat list + composer, centered at `DesktopContentMaxWidth` on expanded screens while full-bleed on phones
- com/vayunmathur/openassistant/ui/LiteRTChatBubble.kt — chat message bubbles including compact inline bold `tool_activity` labels rendered directly above assistant replies without a card or copy action, and clickable Markdown/citation links via `ui/ChatRichText.kt`
- com/vayunmathur/openassistant/ui/ChatRichText.kt — `buildRichChatText` and `openWebLink` rendering `[[n]](url)` inline citations and standard `[label](url)` Markdown links as `LinkAnnotation.Clickable` spans restricted to `http`/`https` schemes via `ExternalIntents.launch`
- com/vayunmathur/openassistant/ui/LiteRTChatInput.kt
- com/vayunmathur/openassistant/ui/SettingsPage.kt
- com/vayunmathur/openassistant/ui/A2uiSurfaceView.kt — Compose renderer for A2UI surfaces
### domain/ — pure, unit-tested
- com/vayunmathur/openassistant/domain/AssistantToolSpecs.kt — tool names/descriptions/params
- com/vayunmathur/openassistant/domain/ToolPromptFormatter.kt — `ToolPromptFormat` (`LEGACY_GEMMA4` matching baked `gemma4_prefix.kv`, `COMPACT` with untruncated descriptions and stripped parameter boilerplate, `COMPACT_ROUTED` using `ToolRouter`), selectable via `ChatRequest.toolPromptFormat`
- com/vayunmathur/openassistant/domain/ToolRouter.kt — pure zero-dependency on-device keyword/phrase/pack router (`ToolRouterData.kt`) over all 78 tools selecting top-K (default 12) + 4 core tools with multi-domain balancing and broad fallback
- com/vayunmathur/openassistant/domain/ToolCalls.kt — call parsing, markup stripping, arg coercion
- com/vayunmathur/openassistant/domain/ToolCallNormalizer.kt — small-model tool-name aliasing (`web_read_article`, `get_food_cart`, `travel_get_trip_summaries`, `create_calen_event`, `get_calen_events`, etc.), conservative unique Levenshtein <= 2 typo recovery, and verbatim prompt-URL host recovery for `web_read`
- com/vayunmathur/openassistant/domain/RuntimeContext.kt — one-line current-date, live-news (`kind="news"`) vs evergreen (`kind="text"`) search guidance, inline `[[n]](source:n)` citation, timeless direct-reply, and impossible-action/missing-app anti-hallucination context prefix injected once on the first user turn when `web_search` is active, keeping baked `gemma4_prefix.kv` unchanged
- com/vayunmathur/openassistant/domain/ChatMarkdownLinks.kt — pure character-level scanner extracting `[[n]](https://...)` inline citations (preserving visible `[n]` brackets) and standard `[label](https://...)` Markdown links outside code spans while stripping non-`http`/`https` schemes, plus `resolveSourceCitations` replacing only explicit model-authored `(source:N)` targets with exact host-stored search/read URLs (never rewriting plain `[N]`, flattening out-of-range `source:` targets to plain labels)
- com/vayunmathur/openassistant/domain/ToolLoop.kt — generate/call/respond loop invoking optional `preflightCheck(ParsedToolCall)` (short-circuiting unavailable `WRITE_CONFIRM` companion tools before confirmation), `onToolStart(ParsedToolCall)`/`onToolEnd(ParsedToolCall, String)` callbacks, and recording `ExecutedToolCall(name, result)` on `ToolLoopOutcome.Finished`
- com/vayunmathur/openassistant/domain/ToolActivityLabels.kt — curated in-progress/completed human labels for all 78 tools (with arg-aware `Searching the news…`/`Searched the news` for `web_search(kind="news")` vs `Searching the internet…`/`Searched the internet` for text searches, and humanized non-`snake_case` fallback), `TOOL_ACTIVITY_ROLE` (`"tool_activity"`), and `ToolActivityTracker` for inline chat activity rows (excluded from model prompt history in `InferenceService`)
- com/vayunmathur/openassistant/domain/SystemPromptComposer.kt — pure composition and legacy normalization keeping the built-in system prompt locked and appending optional user instructions under `Additional user instructions:`
- com/vayunmathur/openassistant/domain/ToolResultFallback.kt — pure user-facing fallback formatter used by `MamlChatEngine` when a post-tool generation round is blank or degenerate, avoiding tool-less regeneration that contradicts executed writes
- com/vayunmathur/openassistant/domain/WavDecoder.kt
- com/vayunmathur/openassistant/domain/JsonSchemaValidator.kt
- com/vayunmathur/openassistant/domain/HistoryFit.kt
- com/vayunmathur/openassistant/domain/A2uiBlocks.kt — split/restore ```a2ui blocks, streaming-safe
- com/vayunmathur/openassistant/domain/A2uiEnvelope.kt — block → A2UI protocol messages, action → user turn
- com/vayunmathur/openassistant/domain/ModelLoadFailure.kt — missing vs incomplete vs refused model load, for the error text
- com/vayunmathur/openassistant/domain/HostMarkers.kt — regex-free parsing of the `[HostSendMsg …]` / `[HostConfirm …]` / `[HostCancel …]` turns (a companion-object Regex in InferenceService crashed service initialisation on Android's ICU regex compiler, #928); engine factory/load Errors are likewise converted to a typed ModelLoadFailure in InferenceService rather than crashing
- com/vayunmathur/openassistant/domain/WebPageExtractor.kt — on-device readable-text extraction (title + block text, chrome stripped) and the web_read URL policy; a small tolerant duplicate of the readability idea (news's richer extractor is module-private to news)
- com/vayunmathur/openassistant/domain/ReplyStream.kt — bounded chunk buffer between cumulative model callbacks and the DB writer (<=64 pending chunks, 32k live snapshot cap)
- com/vayunmathur/openassistant/domain/TurnGate.kt — bounded concurrent turns (max 3 active, per-conversation serialisation)
- com/vayunmathur/openassistant/domain/CarVoiceState.kt — pure Android Auto voice-only state machine, `CAR_VOICE_SYSTEM_HINT`, and `formatForCarTts` spoken-output sanitizer (unit-tested)
### platform/ — ViewModel, engine + tool registry
- com/vayunmathur/openassistant/platform/AppBackupAgent.kt — platform backup agent: codec-exported `passwords-db` (via `SqlCipherDbCodec`) plus `datastore_default`; raw DB, `secure_prefs` and external model files are excluded in `res/xml/data_extraction_rules.xml`
- com/vayunmathur/openassistant/platform/AssistantViewModel.kt
- com/vayunmathur/openassistant/platform/MamlChatEngine.kt
- com/vayunmathur/openassistant/platform/MamlChatTypes.kt — `HistoryTurn`, `ChatRequest`, `ChatResult`, and `RealTextModel` adapter for `MamlChatEngine`
- com/vayunmathur/openassistant/platform/AssistantDeviceTools.kt
- com/vayunmathur/openassistant/platform/AssistantCoreToolIntents.kt — core cross-app intent back ends (notes/todo/contacts/calendar/family/music/email/clock/weather/calculator/maps incl. `maps_search_places`/`maps_get_saved_places`/taxi/astronomy `TonightIntent`/translate `translateText`) with host summarizers
- com/vayunmathur/openassistant/platform/AssistantToolIntents.kt — commerce/communicate/travel/photos/youpipe/files intent back ends, complete 27-app `APP_NAMES` map, `WRITE_CONFIRM_INTENT_TARGETS` map for pre-confirmation availability checks, live-info missing-app `web_search` fallback list, and `launchIntent`/`launchIntentU` with null-launcher (`LauncherUnavailableException`) and missing/outdated-app (`MissingAppException`) guards
- com/vayunmathur/openassistant/platform/AssistantToolSummarizers.kt — host-capped tool output summarizers (`summarizeNotes`, `summarizeContacts`, `summarizeCalendarEvents`, `summarizeTodos`, `summarizeEmails`, `summarizePlaces`, commerce/messaging summarizers, `parseSetCartItems`, `filterContacts`)
- com/vayunmathur/openassistant/platform/AudioRecorder.kt
- com/vayunmathur/openassistant/platform/AssistantTools.kt — tool registry binding `ASSISTANT_TOOL_SPECS` to handlers, `WRITE_CONFIRM` pending-call gating, and `unavailableTargetMessage` companion-activity preflight checks
- com/vayunmathur/openassistant/platform/AssistantCatalog.kt — A2UI component catalog + its prompt section
- com/vayunmathur/openassistant/platform/A2uiController.kt — owns the A2UI engine; events → user turns
- com/vayunmathur/openassistant/platform/A2uiComposeState.kt — snapshot-state registry + data model
### util/ — inference service
- com/vayunmathur/openassistant/util/InferenceService.kt — cross-app intent inference (300 s whole-job budget covering queue/engine-init/generation, one terminal reply per request via the job's replied guard plus a watchdog; returns `START_NOT_STICKY`, stops immediately on `null` restart intents without calling `startForeground()`, and promotes to foreground in `onStartCommand` via `tryStartInferenceForegroundTask()` so background-start restrictions never crash the process; failed standard turns await `MamlChatEngine.closeAndAwait()` under `engineLock` before recreating the engine so old GPU allocations and any lost `VkDevice` are released before retry) — `onStartCommand` reads cross-app extras defensively: an unmarshallable/mistyped extra is logged and dropped (with an error result when the receiver itself read cleanly), never a process crash; the additive `wear_query` extra (RECEIVER, no schema) queues an `InferenceJob.Wear` instead of structured extraction
- com/vayunmathur/openassistant/util/MessageStore.kt — message/pending-call persistence for InferenceService
- com/vayunmathur/openassistant/util/InferenceJobs.kt — queued job types (intent and wear jobs carry the one-terminal-reply guard), the default system-prompt text, and the extraction system prompt
### service/ — wear inference + foreground (plus the system assistant surfaces above)
- com/vayunmathur/openassistant/service/WearInferenceRunner.kt — ephemeral voice-query discipline for InferenceService (watch and Android Auto car turns): gated tool-enabled chat, plain-text `text_result` reply, timeout/watchdog, Pending reported as needing phone confirmation
- com/vayunmathur/openassistant/service/InferenceForeground.kt — InferenceService's foreground notification promotion
### service/car/ — Android Auto voice-only assistant
- com/vayunmathur/openassistant/service/car/OpenAssistantCarAppService.kt — `CarAppService` entry point (`CATEGORY_POI_APP`)
- com/vayunmathur/openassistant/service/car/OpenAssistantCarSession.kt — session lifecycle + `RECORD_AUDIO` permission request + `onNewIntent` hands-free re-trigger
- com/vayunmathur/openassistant/service/car/OpenAssistantCarScreen.kt — minimal driving-safe `MessageTemplate` (state + Speak/Stop action only, zero transcripts/answers)
- com/vayunmathur/openassistant/service/car/CarVoiceController.kt — hands-free voice turn orchestrator (auto-start, barge-in/stop, lifecycle teardown)
- com/vayunmathur/openassistant/service/car/CarVoiceAudio.kt — `USAGE_ASSISTANT` transient-ducking audio focus, `SpeechRecognizer` input, and `TextToSpeech` output
- com/vayunmathur/openassistant/service/car/CarVoiceInference.kt — Gemma 4 model readiness check + `InferenceService` `car_voice_query` IPC helper
### Watch experience (ui/ + data/ + domain/ + platform/ + sync/)
- com/vayunmathur/openassistant/ui/WearMainActivity.kt — watch entry (WearShellActivity): upfront RECORD_AUDIO gate via WearPermissionsGate and voice orchestration
- com/vayunmathur/openassistant/ui/WearRoute.kt, WearAssistantScreen.kt — the single voice-query screen (mic button, partial transcript, answer caption)
- com/vayunmathur/openassistant/domain/WearQueryState.kt — pure query state machine (unit-tested)
- com/vayunmathur/openassistant/data/WearAssistantStore.kt — watch link + query state (in-memory only)
- com/vayunmathur/openassistant/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
- com/vayunmathur/openassistant/platform/WearVoiceInput.kt — system SpeechRecognizer wrapper (availability-checked, partial results)
- com/vayunmathur/openassistant/platform/WearVoiceOutput.kt — system TextToSpeech wrapper (availability-checked, tap-to-stop)
- com/vayunmathur/openassistant/sync/WearAssistantSync.kt — phone conduit client node; query -> InferenceService wear entry -> answer message (query-id deduplicated)
- com/vayunmathur/openassistant/sync/ConduitWakeReceiver.kt — phone-only urgent conduit wake receiver (`CONDUIT` permission) waking a dead or cached-frozen phone process on `/openassistant/query`
- com/vayunmathur/openassistant/sync/WearLinkBridge.kt — watch conduit client node; query send, answer receive into the store

## Verify (this module only)
```
./gradlew :openassistant:compileDevKotlin
./gradlew :openassistant:testDevUnitTest
./gradlew :openassistant:lint :openassistant:lintVitalRelease
./gradlew :openassistant:checkMetadata
./gradlew :openassistant:metadata   # regenerate listing screenshots (phone + wear) after UI changes
```
