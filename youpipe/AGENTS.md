# AGENTS.md — youpipe/ (':youpipe')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `youpipe/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> youpipe (release by default)._
- TV banner: `android:banner="@drawable/tv_banner"` on the application and on `ui.tv.TvMainActivity` (Modern-Apps banner family PNGs in `drawable-xhdpi`/`drawable-xxhdpi`: shared #17191F background, red accent chip with the `play_arrow` launcher-icon symbol, white "YouPipe" wordmark); phone icons are unchanged.
- Gradle: :youpipe / dir: youpipe/
- Package roots present: ui, data, domain, platform, network, nativeext, intents
- Entry files: MainActivity.kt, Route.kt, Navigation.kt, YouPipeApplication.kt
- Deps: :library:image, :youpipe:extractor, :sdk:cast, :library:room, :library:work, :library:network, :library:xr
- Metadata: metadata_data/youpipe.md (present)
- Form factors: phone, tablet, TV (`ui.tv.TvMainActivity`), and Android XR (`SpatialAppHost`); no watch build (`-PformFactor=watch` is rejected)
- Rust: yes / screenshotTest: yes

## Overview
**Purpose:** An ad-free Material 3 YouTube client (NewPipe extractor lineage) with subscriptions, history, downloads, and recommendations. Requires internet.
**Key features:**
- Subscription feed with categories, auto-refresh (`SubscriptionFetchTask`), watch history + resume, playlists, and Watch Later
- Video playback via Media3/ExoPlayer with SABR streaming and transparent bounded 2 MiB `&range=` chunking for non-SABR `googlevideo.com` streams (`platform/ChunkedYoutubeDataSource`), on-device AI sponsor-skip across all 8 SponsorBlock categories (3.53 MB int8 neural cue sequence tagger in `assets/youpipe_sb_v5.bin` with pure-CPU Rust inference via `YouPipeNative`, falling back to `domain/SponsorSegmentDetector` when native code is absent) and honest title rewriting for clickbait (no visual clickbait flags or feed hiding; 11.39 MB int4 pretrained `t5-efficient-mini` clickbait gate + DeArrow title rewriter in `assets/youpipe_title_t5_v5.bin` with pure-CPU Rust inference via `YouPipeNative`, combined AI assets 14.92 MB < 15 MB, falling back to `domain/ClickbaitAnalyzer` + `domain/TitleGenerator` when native code is absent; no SponsorBlock server, DeArrow thumbnails only), chapters, background audio, and Picture-in-Picture
- Offline downloads (`DownloadManager`/`DownloadWorker`/`ChunkedFileDownloader`) using bounded 2 MiB `&range=` work-stealing chunk queues with per-chunk exponential-backoff retries (`domain/YouTubeRangeChunking`) and import/export, plus Cast-to-TV via `:sdk:cast`
- Local recommendations engine with tunable interests/keywords and impression tracking
**Architecture / data-flow:** Tabbed-pager `ui/` (`Loading` + `Home`/`Subscriptions`/`History`/`Saved`/`Settings` tabs + `VideoPage`/`ChannelPage`/dialog routes) over `platform/YouPipeViewModel` → `data/` Room (`SubscriptionDatabase`, repository + per-entity stores) fed by `SubscriptionFetchTask` (bounded parallel channel refreshes via `Semaphore(5)`, persisting resolved `@handle` -> `UC...` channel IDs in place) and the Rust InnerTube extractor (`rustNativeLib youpipe_extractor`) bridged via `nativeext/YouPipeNative` + `network/Extractor.kt`; playback runs through `platform/PlaybackService` + the `network/sabr/` session stack. `onCreateBeforeContent` touches the VM so its hourly task arms, then resolves the launch backstack (share-target → watch link → persisted default page). Startup holds `Route.Loading` (`ui/YouPipeLoadingScreen.kt`, keeping the bottom nav bar/rail visible in `Navigation.kt` via `MainNavigation`'s `bottomBar`/`startBar` slots and the search bar visible inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` with a clean empty body) via `rememberLoadingNavBackStack` until `YouPipeViewModel.hasLoaded` flips true after the initial start route's local Room data loads (preserving any deep-linked routes pushed above it), then crossfades (`LoadingPage()`) to the target root tab; non-Saved Watch later seeding, 30-day cache/impression pruning, and `youpipe_sb_v5.bin` / `youpipe_title_t5_v5.bin` pre-warming run after `hasLoaded` flips true. `YouPipeRecommendations` runs local Room reads concurrently, publishes ranked local (`RELATED` + `SUBSCRIPTION`) candidates immediately while keeping `recommendationsLoading` true until remote (`TRENDING` + `TOP_CHANNEL` + `SEARCH`) candidates merge, and caches `author -> channelId` lookups in memory with a TTL. TV mirrors startup with `TvRoute.Loading` in `ui/tv/TvNavigation.kt` (`TvAppFrame(isRefreshing = true)`) plus explicit `hasLoadedRecommendations`, `hasLoadedSubscriptions`, and `hasLoadedSubscriptionCategories` guards on `TvHomeFeedPage` and `TvSubscriptionsPage`.
**Entry points + reading order:** `Route` (`Loading` / `Home` / `Subscriptions` / `History` / `Saved` / `Settings` / `VideoPage` / `ChannelPage` / `SubscriptionVideosPage` / `PlaylistDetail` / `Downloads` + dialogs) → `MainActivity.kt` (`resolveInitialBackStack`) → `ui/YouPipeLoadingScreen.kt` → `ui/VideoPage.kt` → `platform/YouPipeViewModel.kt` → `network/Extractor.kt` → `data/SubscriptionRepository.kt`.
**Gotchas:**
- `resolveInitialBackStack` runs synchronously in `onCreate` (before `setContent`) — keep it side-effect free
- Leaving `VideoPage` (system Back, continuous bottom-sheet swipe-down on the video, or PiP close) deliberately does NOT stop `PlaybackService`; `Route.VideoPage` is registered with `BackdropPage()` inside `MainNavigation` (which renders the tab `BottomNavBar` / expanded `NavigationRail` and `ui/YouPipePlayingBottomBar` beside the base scene and draws `VideoPage` full-screen above both), keeping the underlying browse screen and its tab chrome composed live behind `VideoPage` while dragging downward (stacked `VideoPage(A) -> VideoPage(B)` mounts only the active `VideoPage` over the last non-`VideoPage` screen, and dialogs pushed above `VideoPage` stack cleanly on top without mounting the mini-player behind them). While the app stays in the foreground outside `Route.VideoPage`, video stays enabled and `ui/YouPipePlayingBottomBar` (`YouPipeNowPlayingBar`) renders live video inside its 16:9 thumbnail box alongside play/pause, stop, and tap-to-reopen controls. When `MainActivity` backgrounds (`onStop`, outside rotation/casting) or the task is removed, `PlaybackService.setVideoTrackEnabled(false)` switches to audio-only mode and re-enables video on `onStart`. Reopening the active video reuses the loaded `VideoState` and preserved track selection (`VideoTrackSelection`) without re-extracting or re-preparing the stream. Playback speed always steps in fixed 0.05x increments (`domain/PlaybackSpeedPolicy`) with pitch fixed at 1.0x on phone and TV
- SABR attestation goes through the `network/sabr/` WebView/token stack — `SharedWebViewRuntime` tracks a monotonic renderer generation so WebView renderer death invalidates stale `LocalDomPoTokenGenerator` instances immediately, `YoutubeSabrSession` hot-swaps expired sessions on `RELOAD_PLAYER_RESPONSE` (UMP part 46) or HTTP 403/410 via `SabrInfoReloader` and rotates `googlevideo` `mn` hosts on unreachable nodes, and `SabrNgSessionStore` bounds cached info and evicts entries past their `expire=` timestamp
- Subtitles are extracted as TTML (`MediaFormat.TTML`) with relative `baseUrl` normalization and WEB metadata fallback (`TranscriptFetcher` rewrites `&fmt=vtt` for on-device AI analysis); `platform/SubtitleMediaSources` attaches lazy, error-isolated TTML-deduplicating subtitle sources once via `MergingMediaSource(adjustPeriodTimeOffsets = true)`, and phone/TV players bind exact `TrackSelectionOverride`s plus 1-shot automatic stream reload on recoverable playback errors

## Android XR (same APK on headsets)
The build-logic app convention injects `android.software.xr.api.spatial` plus the XR controller/hand-tracking/eye-tracking input features, all `required="false"`, and `PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` into the merged manifest (nothing XR is hand-written in this module's manifest). `MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost`: on headsets with spatial UI the phone UI renders in a spatial panel; everywhere else it renders directly, unchanged. `ui.tv.TvMainActivity` is a separate activity and is not wrapped, so the TV experience is untouched.

## Key files
### Root — entry + navigation
- com/vayunmathur/youpipe/MainActivity.kt — share/deep-link backstack, default page
- com/vayunmathur/youpipe/Route.kt
- com/vayunmathur/youpipe/Navigation.kt
- com/vayunmathur/youpipe/YouPipeApplication.kt
### data/ — subscriptions, playlists, recommendations (Room)
- com/vayunmathur/youpipe/data/SubscriptionDatabase.kt — also `DB_NAME`, the preserved/excluded backup table lists and `youpipeDbConfigs` (mints the SQLCipher passphrase on a fresh restore target)
- com/vayunmathur/youpipe/data/SubscriptionRepository.kt
- com/vayunmathur/youpipe/data/Subscription.kt
- com/vayunmathur/youpipe/data/SubscriptionVideo.kt
- com/vayunmathur/youpipe/data/SubscriptionCategory.kt
- com/vayunmathur/youpipe/data/SubscriptionCategoryStore.kt
- com/vayunmathur/youpipe/data/Playlist.kt
- com/vayunmathur/youpipe/data/PlaylistStore.kt
- com/vayunmathur/youpipe/data/HistoryVideo.kt
- com/vayunmathur/youpipe/data/DownloadedVideo.kt
- com/vayunmathur/youpipe/data/CachedRelatedVideo.kt
- com/vayunmathur/youpipe/data/ChannelPreference.kt
- com/vayunmathur/youpipe/data/KeywordPreference.kt
- com/vayunmathur/youpipe/data/RecommendationPreferences.kt
- com/vayunmathur/youpipe/data/RecommendationImpression.kt
- com/vayunmathur/youpipe/data/RecommendationStore.kt
- com/vayunmathur/youpipe/data/AiLabelCache.kt — per-video AI labels (segments/clickbait/frame) in `files/ai_labels/`, keyed by SHA-256 of the video id and stamped with `MODEL_VERSION = "v5.1"` so older cached entries invalidate in place; transcripts are not stored
### intents/ — validated launch & assistant IPC
- com/vayunmathur/youpipe/intents/YouPipeLaunchIntent.kt — validated contract for `MainActivity` and its share aliases (`.ShareWatchLater`, `.SharePlaylist`): enforces `http`/`https` schemes, YouTube host allowlist, MIME type, and shared text bounds before routing
- com/vayunmathur/youpipe/intents/GetSubscriptionsLatestIntent.kt — `youpipe_get_subscriptions_latest`: newest cached subscription videos (query/category filter, limit ≤10, titles ≤120 ch, metadata only — no transcripts/descriptions/playback); Room reads only, never triggers a refresh
- com/vayunmathur/youpipe/intents/YouPipeAssistantShaping.kt — pure provider-side caps/clamps for both intents (DTOs in `library/intents/youpipe/`); guarded by the signature `ACCESS_YOUPIPE` permission
### nativeext/ — Rust extractor, local JS decoder & on-device AI bridge
- com/vayunmathur/youpipe/nativeext/YouPipeNative.kt — sole `NativeLoader.load("youpipe_extractor")` owner; exposes InnerTube extraction, the local pure-Rust YouTube `base.js` player metadata + `sig`/`n` batch decoder (`decoderPlayerMetadata`, `decoderDecodeBatch`) backed by `src/main/rust/src/decoder*.rs` over the shared `ma_js_engine` crate (`library/js-engine/src/main/rust`), SponsorBlock v5 model init (`initSponsorBlockModel`) / inference (`detectSponsorSegmentsJson`) backed by `src/main/rust/src/sb_v5_*.rs`, and Title T5 v5 model init (`initTitleModel`) / inference (`rewriteTitleJson`) backed by `src/main/rust/src/title_t5_*.rs`
### network/ — extraction + SABR
- com/vayunmathur/youpipe/network/Extractor.kt
- com/vayunmathur/youpipe/network/NativeExtractor.kt
- com/vayunmathur/youpipe/network/NativeYoutubeDecoder.kt — lazy `YoutubeJavaScriptDecoder` implementation (registered in `YouPipeApplication.onCreate`) bridging `:youpipe:extractor`'s `YoutubeApiDecoder` / `YoutubeJavaScriptPlayerManager` to `YouPipeNative`'s local Rust `base.js` decoder without eagerly loading native libraries during JVM tests
- com/vayunmathur/youpipe/network/MyDownloader.kt
- com/vayunmathur/youpipe/network/TranscriptFetcher.kt — fetches the extractor's timed-caption (WebVTT) track via `NetworkClient`; the transcript never leaves the device
- DeArrow thumbnails (only) come from `network/Extractor.kt` `getDeArrowBranding`/`trustedThumbnailUrl` and `domain/FramePicker.kt` (branding timestamps exclusively from static R2 shards on `static.maproj.org`; replacement frames resolve locally to YouTube's `i.ytimg.com/vi/<id>/hq{1,2,3}.jpg` endpoints on feeds and nearby chapter previews or cropped `i.ytimg.com/sb/...` storyboard tiles on watch pages); DeArrow titles are not used — titles are generated on device
### domain/ — recommendations + on-device AI (pure, no Android)
- com/vayunmathur/youpipe/domain/Recommender.kt
- com/vayunmathur/youpipe/domain/PlaybackSpeedPolicy.kt — fixed 0.05x speed snapping/stepping (`0.25x..2.0x`) with pitch locked to 1.0x
- com/vayunmathur/youpipe/domain/VideoSheetDragMath.kt — pure geometry, alpha/corner interpolation, and release-threshold math for the continuous bottom-sheet video collapse gesture
- com/vayunmathur/youpipe/domain/YouTubeRangeChunking.kt — pure `googlevideo.com` URL/live detection, `clen=` parsing, bounded 2 MiB `&range=` chunk planning, and jittered exponential-backoff retry policy
- com/vayunmathur/youpipe/domain/AiModels.kt — `TranscriptCue`, `AiSegment`, `ClickbaitResult`, `RepresentativeFrame`, `AiCategories`, `SegmentAction`
- com/vayunmathur/youpipe/domain/VttParser.kt — WebVTT timed-caption parsing (rolling-caption dedupe)
- com/vayunmathur/youpipe/domain/TrainedModels.kt — pure-Kotlin fallback hashed n-gram logistic model parser (used only when native inference is absent, e.g. JVM unit tests)
- com/vayunmathur/youpipe/domain/TitleGenerator.kt — pure-Kotlin fallback title ranker used when native T5 inference is unavailable
- com/vayunmathur/youpipe/domain/SponsorSegmentDetector.kt — pure-Kotlin fallback segment detector (10 s windows scored per category with hysteresis decoding and overlap resolution, used when native inference is unavailable such as JVM unit tests) and playhead `actionAt` decision helper
- com/vayunmathur/youpipe/domain/ClickbaitAnalyzer.kt — pure-Kotlin fallback clickbait scorer and chapter/sentence honest-title extractor used when native T5 inference is unavailable
- com/vayunmathur/youpipe/domain/FramePicker.kt — local YouTube real-frame picker (`hq{1,2,3}.jpg`, nearby chapter previews, and storyboard sprite-sheet tile crops for DeArrow timestamps, plus midpoint chapter preview for AI analysis)
### ui/ — tabs, feed, search, library
- com/vayunmathur/youpipe/ui/YouPipeLoadingScreen.kt — startup `Route.Loading` screen keeping home search bar chrome visible inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` while `hasLoaded` is false
- com/vayunmathur/youpipe/ui/VideoPage.kt
- com/vayunmathur/youpipe/ui/VideoPageModels.kt
- com/vayunmathur/youpipe/ui/VideoPlayer.kt
- com/vayunmathur/youpipe/ui/VideoPlayerViewState.kt
- com/vayunmathur/youpipe/ui/VideoSheetDragState.kt — interactive `Animatable` sheet collapse state, `videoSheetDragGesture`, and `VideoSheetMiniBarChrome`
- com/vayunmathur/youpipe/ui/VideoPlayerPlaybackState.kt
- com/vayunmathur/youpipe/ui/VideoPlayerPlaybackEffects.kt
- com/vayunmathur/youpipe/ui/VideoPlayerSeekRow.kt
- com/vayunmathur/youpipe/ui/VideoPlayerTopControls.kt
- com/vayunmathur/youpipe/ui/YouPipeNowPlayingBar.kt — stateless docked mini-player bar (mirrors Music's `NowPlayingBar`)
- com/vayunmathur/youpipe/ui/YouPipePlayingBottomBar.kt — binds `YouPipeNowPlayingBar` to `PlaybackService` outside `Route.VideoPage`
- com/vayunmathur/youpipe/ui/VideoPlayerChapterSheet.kt
- com/vayunmathur/youpipe/ui/VideoPlayerCasting.kt
- com/vayunmathur/youpipe/ui/VideoPlayerNotificationProgressBar.kt
- com/vayunmathur/youpipe/ui/VideoDetails.kt
- com/vayunmathur/youpipe/ui/VideoDetailScreen.kt
- com/vayunmathur/youpipe/ui/VideoFormatting.kt
- com/vayunmathur/youpipe/ui/VideoSections.kt
- com/vayunmathur/youpipe/ui/VideoRow.kt
- com/vayunmathur/youpipe/ui/FeedGrid.kt
- com/vayunmathur/youpipe/ui/SearchPage.kt
- com/vayunmathur/youpipe/ui/ChannelPage.kt
- com/vayunmathur/youpipe/ui/SubscriptionsPage.kt
- com/vayunmathur/youpipe/ui/SubscriptionVideosPage.kt
- com/vayunmathur/youpipe/ui/HistoryPage.kt
- com/vayunmathur/youpipe/ui/SavedPage.kt
- com/vayunmathur/youpipe/ui/PlaylistDetailPage.kt
- com/vayunmathur/youpipe/ui/DownloadedVideosPage.kt
- com/vayunmathur/youpipe/ui/LinkifiedText.kt
- com/vayunmathur/youpipe/ui/dialogs/AddToPlaylist.kt
- com/vayunmathur/youpipe/ui/dialogs/ClearHistoryDialog.kt — `Route.ClearHistoryDialog` host + stateless content
- com/vayunmathur/youpipe/ui/dialogs/DownloadOptionsDialog.kt — `Route.DownloadOptionsDialog(videoID)` host + stateless content; confirming enqueues via `DownloadManager`
- com/vayunmathur/youpipe/ui/tv/TvClearHistoryDialog.kt — shared TV clear-history confirmation, hosted as `TvRoute.ClearHistoryDialog`
- com/vayunmathur/youpipe/ui/dialogs/AddToWatchLater.kt
- com/vayunmathur/youpipe/ui/dialogs/CreatePlaylist.kt
- com/vayunmathur/youpipe/ui/dialogs/CreateSubscriptionCategory.kt
### ui/ — settings
- com/vayunmathur/youpipe/ui/SettingsPage.kt
- com/vayunmathur/youpipe/ui/GeneralSettingsPage.kt
- com/vayunmathur/youpipe/ui/SponsorBlockSettingsPage.kt
- com/vayunmathur/youpipe/ui/RecommendationsSettingsPage.kt
- com/vayunmathur/youpipe/ui/ManageInterestsPage.kt
- com/vayunmathur/youpipe/ui/DataSettingsPage.kt
### platform/ — ViewModel, playback, downloads, sync
- com/vayunmathur/youpipe/platform/AppBackupAgent.kt — key/value backup agent (manifest `backupAgent`, no `fullBackupOnly`): settings DataStore + codec-exported database zip
- com/vayunmathur/youpipe/platform/YouPipeDbBackupCodec.kt — `SqlCipherDbCodec` round-trip (plaintext export, re-encrypt under the new device's key) with the cache tables in `YOUPIPE_EXCLUDED_TABLES` stripped in both directions; never back up the raw `passwords-db` file or `secure_prefs` (see `res/xml/data_extraction_rules.xml`)
- com/vayunmathur/youpipe/platform/YouPipeViewModel.kt
- com/vayunmathur/youpipe/platform/YouPipeUiContract.kt
- com/vayunmathur/youpipe/platform/YouPipeVideoLoading.kt
- com/vayunmathur/youpipe/platform/YouPipeAiAnalysis.kt — per-video analysis orchestration (`AiLabelCache` → transcript → native Rust SponsorBlock v5 tagger + native Rust T5 v5 clickbait gate/title rewriter with pure-Kotlin fallback → representative frame), publishing watch-page `+CTX` clickbait results back into `clickbaitCache`, and off-main deduplicated feed-row T5 scoring (`scoreClickbaitForVideos` / `scoreClickbaitForVideosAsync`, preferring on-disk `AiLabelCache` entries over feed-only re-inference) across all phone and TV browse/library surfaces plus the docked mini-player; chapter-title fallback when a video has no captions, and offline downloaded playback loads cached `AiLabelCache` SponsorBlock segments + honest titles when present
- com/vayunmathur/youpipe/platform/PlaybackService.kt
- com/vayunmathur/youpipe/platform/ChunkedYoutubeDataSource.kt — transparent Media3 `DataSource` slicing open-ended non-SABR `googlevideo.com` playback into sequential bounded 2 MiB `&range=` requests
- com/vayunmathur/youpipe/platform/SubtitleMediaSources.kt — lazy, error-isolated subtitle `MediaSource` builder with on-the-fly TTML `<p>` deduplication and single-pass `MergingMediaSource` attachment
- com/vayunmathur/youpipe/platform/DownloadManager.kt
- com/vayunmathur/youpipe/platform/DownloadWorker.kt
- com/vayunmathur/youpipe/platform/ChunkedFileDownloader.kt — work-stealing 2 MiB parallel chunk downloader with per-chunk jittered exponential-backoff retries and rollback-safe monotonic progress accounting
- com/vayunmathur/youpipe/platform/SubscriptionFetchTask.kt
- com/vayunmathur/youpipe/platform/YouPipeRecommendations.kt
- com/vayunmathur/youpipe/platform/YouPipeRecommendationSettings.kt
- com/vayunmathur/youpipe/platform/YouPipePlaylistOps.kt
- com/vayunmathur/youpipe/platform/YouPipeImportExport.kt
- com/vayunmathur/youpipe/platform/CastPlayback.kt
### network/sabr/ — SABR session + attestation stack
- com/vayunmathur/youpipe/network/sabr/SabrNgSession.kt
- com/vayunmathur/youpipe/network/sabr/SabrNgSessionStore.kt
- com/vayunmathur/youpipe/network/sabr/SabrNgSourceSpec.kt
- com/vayunmathur/youpipe/network/sabr/SabrNgDashMediaSource.kt
- com/vayunmathur/youpipe/network/sabr/SabrNgDownloadHelper.kt
- com/vayunmathur/youpipe/network/sabr/SabrNgSegmentDataSource.kt
- com/vayunmathur/youpipe/network/sabr/SabrRequestCoordinator.kt
- com/vayunmathur/youpipe/network/sabr/SabrFfmpegMuxer.kt
- com/vayunmathur/youpipe/network/sabr/SabrAttestationRetryHandler.kt
- com/vayunmathur/youpipe/network/sabr/SabrDownloadException.kt
- com/vayunmathur/youpipe/network/sabr/LocalDomPoTokenProvider.kt
- com/vayunmathur/youpipe/network/sabr/LocalDomPoTokenGenerator.kt
- com/vayunmathur/youpipe/network/sabr/SabrLocalDomPoTokenUtil.kt
- com/vayunmathur/youpipe/network/sabr/SharedWebViewRuntime.kt
- com/vayunmathur/youpipe/network/sabr/YoutubePageAttestationBootstrap.kt

## On-device AI quality

SponsorBlock segment detection runs on device via the v5 neural cue sequence
tagger (`assets/youpipe_sb_v5.bin`, 3.53 MB per-out-channel int8 binary) in
pure-CPU Rust (`youpipe/src/main/rust/src/sb_v5_{bpe,features,ops,model,decode}.rs`),
bridged through `YouPipeNative.initSponsorBlockModel` and
`YouPipeNative.detectSponsorSegmentsJson`. Architecture: shared 8,192-vocab
`SimpleByteBPE` tokenizer (`emb_dim = 96`, mean + importance-attention cue
pooling), gap-aware cue augmentation (`<= 6 s` synthetic `[GAP]` spans), 47
standardized static features + 5 dynamic cosine features (title, ±1 cue, ±5
cue window), linear projection (`d_model = 256`), 4 residual dilated Conv1d
blocks (`kernel = 5`, dilations `1, 2, 4, 8`), 2-layer bidirectional GRU
(`hidden = 192` per direction with residual connection), 2-layer MLP head, and
17-state BIO linear-chain CRF Viterbi decoding with per-category bias,
`merge_gap`, and `min_dur` post-processing.

Clickbait screening and honest title rewriting run on device via the v5
pretrained `google/t5-efficient-mini` DeArrow model
(`assets/youpipe_title_t5_v5.bin`, 11.39 MB / 11,388,541 bytes; combined AI
assets with `youpipe_sb_v5.bin` = 14.92 MB / 14,920,979 bytes < 15 MB) in
pure-CPU Rust (`youpipe/src/main/rust/src/title_t5_{tok,ops,load,model,decode}.rs`),
bridged through `YouPipeNative.initTitleModel` and
`YouPipeNative.rewriteTitleJson`. Architecture: pruned 5,120-vocab lossless
SentencePiece Unigram Viterbi tokenizer with 256 byte-fallback tokens, tied
shared int4 group-32 embedding/LM head, 4-layer encoder + 4-layer decoder
(`d_model = 384`, `n_heads = 8`, `d_kv = 64`, `d_ff = 1536`, RMSNorm, 32-bucket
relative position bias, ReLU FFN, symmetric int4 group-64 weights with fp16
scales), standardized int8 clickbait gate head (`1168 -> 128 SiLU -> 1`,
default high-precision threshold `0.770`, balanced threshold `0.345`), and
KV-cached beam=3 decoding (`max_new = 36`, `length_penalty = 0.85`,
`no_repeat_ngram = 3`, `rep_penalty = 1.15`, immediate stutter guard).
`rewriteTitleJson` evaluates the feed-only `(orig_title, channel)` gate first
and skips both transcript encoding and decoding when `gate_prob < 0.770`; when
triggered, it rewrites using chapters + opening ~950-char transcript on watch
pages (or title + channel on feed rows).

Held-out DeArrow test metrics (1,441 clickbait titles; 1,055 with context,
386 feed-only):
- Clickbait gate (high-precision `0.770` default): feed-only P `0.8221` / R `0.2887` / F1 `0.4273` / ROC-AUC `0.7291`; with-context P `0.7520` / R `0.3241` / F1 `0.4530` / ROC-AUC `0.7146` (balanced `0.345`: feed-only P `0.5814` / R `0.8751` / F1 `0.6986`).
- Honest title generation: overall ROUGE-1 `0.3429` / ROUGE-L `0.3257` / BLEU-4 `0.1465` (with-context subset: ROUGE-1 `0.3489` / ROUGE-L `0.3336` / BLEU-4 `0.1505`; feed-only stripped: ROUGE-1 `0.3233` / ROUGE-L `0.3075` / BLEU-4 `0.1393`).
- Pure-CPU Rust inference matches the quantized reference 10/10 exact across the golden test suite (`max_gate_prob_diff = 2.21e-6`), running feed-only gate screening in ~23 ms and full watch-page `+CTX` beam=3 title rewriting in ~376 ms in release builds.

Held-out large test split (2,088 videos including 192 negative videos,
trained on 33,445 videos / 2,067 validation videos):

| category | IoU >= 0.3 P / R / F1 | mean IoU | IoU >= 0.5 P / R / F1 |
| :--- | :--- | :--- | :--- |
| sponsor | 0.831 / 0.691 / 0.754 | 0.877 | 0.801 / 0.665 / 0.727 |
| selfpromo | 0.378 / 0.391 / 0.384 | 0.710 | 0.285 / 0.295 / 0.290 |
| interaction | 0.374 / 0.428 / 0.399 | 0.690 | 0.307 / 0.352 / 0.328 |
| intro | 0.497 / 0.416 / 0.453 | 0.776 | 0.427 / 0.357 / 0.389 |
| outro | 0.432 / 0.704 / 0.536 | 0.816 | 0.397 / 0.647 / 0.492 |
| preview | 0.467 / 0.322 / 0.381 | 0.791 | 0.416 / 0.287 / 0.340 |
| music_offtopic | 0.466 / 0.520 / 0.492 | 0.700 | 0.338 / 0.377 / 0.357 |
| filler | 0.193 / 0.108 / 0.139 | 0.671 | 0.136 / 0.076 / 0.097 |
| **macro** | **0.455 / 0.447 / 0.442** | — | **0.388 / 0.382 / 0.377** |

Pure-CPU Rust inference over a 30-minute (500-cue) transcript runs in ~134 ms
in release builds and matches the quantized reference within `max_em_diff <= 1e-5`
with 10/10 exact decoded segment matches across the golden test suite.
Uncaptioned videos remain undetectable from transcripts (chapter-title
fallback runs without claiming sponsor reads).

## Verify (this module only)
```
./gradlew :youpipe:compileDevKotlin -PformFactor=phone
./gradlew :youpipe:lint :youpipe:lintVitalRelease -PformFactor=phone
./gradlew :youpipe:testDevUnitTest -PformFactor=phone
./gradlew :youpipe:compileReleaseKotlin -PformFactor=tv
./gradlew checkMetadata -PformFactor=phone
```
