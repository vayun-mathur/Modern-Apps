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
- Video playback via Media3/ExoPlayer with SABR streaming, on-device AI sponsor-skip and honest title generation for clickbait (no visual clickbait flags or feed hiding) (trained tiny hashed n-gram models over caption text in `domain/`, weights in `assets/youpipe_ai.bin`; no SponsorBlock server, DeArrow thumbnails only), chapters, background audio, and Picture-in-Picture
- Offline downloads (`DownloadManager`/`DownloadWorker`) with import/export, plus Cast-to-TV via `:sdk:cast`
- Local recommendations engine with tunable interests/keywords and impression tracking
**Architecture / data-flow:** Tabbed-pager `ui/` (`Loading` + `Home`/`Subscriptions`/`History`/`Saved`/`Settings` tabs + `VideoPage`/`ChannelPage`/dialog routes) over `platform/YouPipeViewModel` → `data/` Room (`SubscriptionDatabase`, repository + per-entity stores) fed by `SubscriptionFetchTask` (bounded parallel channel refreshes via `Semaphore(5)`, persisting resolved `@handle` -> `UC...` channel IDs in place) and the Rust InnerTube extractor (`rustNativeLib youpipe_extractor`) bridged via `nativeext/YouPipeNative` + `network/Extractor.kt`; playback runs through `platform/PlaybackService` + the `network/sabr/` session stack. `onCreateBeforeContent` touches the VM so its hourly task arms, then resolves the launch backstack (share-target → watch link → persisted default page). Startup holds `Route.Loading` (`ui/YouPipeLoadingScreen.kt`, keeping the bottom nav bar/rail visible in `Navigation.kt` via `MainNavigation`'s `bottomBar`/`startBar` slots and the search bar visible inside `AppScaffold(isRefreshing = true, refreshEnabled = false)` with a clean empty body) via `rememberLoadingNavBackStack` until `YouPipeViewModel.hasLoaded` flips true after the initial start route's local Room data loads (preserving any deep-linked routes pushed above it), then crossfades (`LoadingPage()`) to the target root tab; non-Saved Watch later seeding, 30-day cache/impression pruning, and `youpipe_ai.bin` pre-warming run after `hasLoaded` flips true. `YouPipeRecommendations` runs local Room reads concurrently, publishes ranked local (`RELATED` + `SUBSCRIPTION`) candidates immediately while keeping `recommendationsLoading` true until remote (`TRENDING` + `TOP_CHANNEL` + `SEARCH`) candidates merge, and caches `author -> channelId` lookups in memory with a TTL. TV mirrors startup with `TvRoute.Loading` in `ui/tv/TvNavigation.kt` (`TvAppFrame(isRefreshing = true)`) plus explicit `hasLoadedRecommendations`, `hasLoadedSubscriptions`, and `hasLoadedSubscriptionCategories` guards on `TvHomeFeedPage` and `TvSubscriptionsPage`.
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
- com/vayunmathur/youpipe/data/AiLabelCache.kt — per-video AI labels (segments/clickbait/frame) in `files/ai_labels/`, keyed by SHA-256 of the video id; transcripts are not stored
### intents/ — validated launch & assistant IPC
- com/vayunmathur/youpipe/intents/YouPipeLaunchIntent.kt — validated contract for `MainActivity` and its share aliases (`.ShareWatchLater`, `.SharePlaylist`): enforces `http`/`https` schemes, YouTube host allowlist, MIME type, and shared text bounds before routing
- com/vayunmathur/youpipe/intents/GetSubscriptionsLatestIntent.kt — `youpipe_get_subscriptions_latest`: newest cached subscription videos (query/category filter, limit ≤10, titles ≤120 ch, metadata only — no transcripts/descriptions/playback); Room reads only, never triggers a refresh
- com/vayunmathur/youpipe/intents/YouPipeAssistantShaping.kt — pure provider-side caps/clamps for both intents (DTOs in `library/intents/youpipe/`); guarded by the signature `ACCESS_YOUPIPE` permission
### nativeext/ — Rust extractor bridge
- com/vayunmathur/youpipe/nativeext/YouPipeNative.kt
### network/ — extraction + SABR
- com/vayunmathur/youpipe/network/Extractor.kt
- com/vayunmathur/youpipe/network/NativeExtractor.kt
- com/vayunmathur/youpipe/network/MyDownloader.kt
- com/vayunmathur/youpipe/network/TranscriptFetcher.kt — fetches the extractor's timed-caption (WebVTT) track via `NetworkClient`; the transcript never leaves the device
- DeArrow thumbnails (only) still come from `network/Extractor.kt` `getDeArrowBranding`/`trustedThumbnailUrl` (static shards, then the self-hosted mirror); DeArrow titles are not used — titles are generated on device
### domain/ — recommendations + on-device AI (pure, no Android)
- com/vayunmathur/youpipe/domain/Recommender.kt
- com/vayunmathur/youpipe/domain/PlaybackSpeedPolicy.kt — fixed 0.05x speed snapping/stepping (`0.25x..2.0x`) with pitch locked to 1.0x
- com/vayunmathur/youpipe/domain/VideoSheetDragMath.kt — pure geometry, alpha/corner interpolation, and release-threshold math for the continuous bottom-sheet video collapse gesture
- com/vayunmathur/youpipe/domain/AiModels.kt — `TranscriptCue`, `AiSegment`, `ClickbaitResult`, `RepresentativeFrame`, `AiCategories`, `SegmentAction`
- com/vayunmathur/youpipe/domain/VttParser.kt — WebVTT timed-caption parsing (rolling-caption dedupe)
- com/vayunmathur/youpipe/domain/TrainedModels.kt — trained hashed n-gram logistic models loaded from `assets/youpipe_ai.bin` (508 KB, format v3): per-category segment weights (16384 buckets, word uni/bi/tri-grams + character 4-grams + window-context tokens, log-count/L2 scaling, for categories with enough training data; rare categories keep 4096-bucket v2 weights) + clickbait, title ranker and keyphrase log-odds (v2 weights carried over verbatim, so clickbait/title behaviour is unchanged); trained offline by `youpipe/tools/ai-train/train_models.py` on SponsorBlock-labeled caption windows; feature hashing/tokenization matches the trainer exactly
- com/vayunmathur/youpipe/domain/TitleGenerator.kt — generated titles: transcript keyphrases/chapter/sentence candidates composed and picked by the trained title ranker (no language model)
- com/vayunmathur/youpipe/domain/SponsorSegmentDetector.kt — 10 s windows scored per category, then sequence decoding (smoothing, hysteresis at 0.6x threshold, minimum durations, merge + snap to cue edges), intro/outro positional gates, higher-confidence category wins overlaps, skip/notify/off decision
- com/vayunmathur/youpipe/domain/ClickbaitAnalyzer.kt — title-style clickbait score; honest title = first content chapter title or first content sentence (never generated)
- com/vayunmathur/youpipe/domain/FramePicker.kt — representative frame = extractor chapter preview at the midpoint of the longest content range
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
- com/vayunmathur/youpipe/platform/YouPipeAiAnalysis.kt — per-video analysis orchestration (cache → transcript → detector/analyzer/frame) and feed clickbait scoring; chapter-title fallback when a video has no captions
- com/vayunmathur/youpipe/platform/PlaybackService.kt
- com/vayunmathur/youpipe/platform/SubtitleMediaSources.kt — lazy, error-isolated subtitle `MediaSource` builder with on-the-fly TTML `<p>` deduplication and single-pass `MergingMediaSource` attachment
- com/vayunmathur/youpipe/platform/DownloadManager.kt
- com/vayunmathur/youpipe/platform/DownloadWorker.kt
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

## On-device AI quality (measured 2026-12-06)

Held-out test split (23 videos of a re-fetched 148-video SponsorBlock
corpus, video-level 70/15/15 split, seed 42, ids frozen in
`tools/ai-train/metrics.json`; 89 hand-labeled videos join
train/validation only; segment match = IoU >= 0.3, trainer in
`youpipe/tools/ai-train/`). The shipped configuration is the v3
weights verbatim with per-category thresholds recalibrated on
validation and sponsor/selfpromo competition in
`SponsorSegmentDetector` (a sponsor window the selfpromo model scores
above 0.8x is suppressed). Retraining on the re-fetched corpus scores
worse on validation (sponsor F1 0.29 vs 0.46 for the shipped weights),
so no retrained weights ship.

| category | shipped config P/R/F1 | current P/R/F1 |
| :--- | :--- | :--- |
| sponsor | 0.35 / 0.67 / 0.46 | 0.55 / 0.40 / 0.46 |
| selfpromo | gated, never fires | 0.60 / 0.18 / 0.27 |
| interaction | gated, never fires | gated, never fires |
| intro | gated, never fires | gated, never fires |
| outro | gated, never fires | 1.00 / 0.13 / 0.22 |
| preview | gated, never fires | fires on validation (0.86), nothing on test |
| music_offtopic | gated, never fires | gated, never fires |
| filler | gated, never fires | gated, never fires |

The sponsor operating point trades recall for precision, chosen on
validation (F1 0.25 at the old 0.25 threshold, 0.51 at 0.35 with
competition); on the held-out split precision rises 0.35 -> 0.55 at
equal F1. Remaining limits: sponsor-adjacent first-party content is
still the top confusion (held-out selfpromo ranges in
`oO9GLC2iKy8` are labeled sponsor by the sponsor model before
competition, and vice versa); partial-coverage reads split into an
FP+FN pair (the Corsair read in `TkHwkWdcX3g` is caught only from
209 s of its 173-218 s span, below the IoU bar); segments shorter
than ~12 s are diluted inside 10 s windows (duration-aware decoding
showed no validation gain, and cue-level boundary refinement no
validation IoU gain, so neither ships); uncaptioned videos are
undetectable from transcripts; brands never seen in training are
caught only via generic phrases ("sponsored by", "use code", "link
in the description"). Inference over a 30-minute synthetic transcript
takes ~60 ms in unit tests. Clickbait F1 and title ranking are
unchanged (weights and threshold carried over verbatim; no labeled
clickbait corpus exists in the trainer to re-tune against).

The hand-labeled set in `tools/ai-train/handlabeled/` has 89 videos
labeled from captions without consulting SponsorBlock labels (125
segments: sponsor 31 in 23 videos, selfpromo 27, interaction 45,
intro 9, outro 11, preview 2; 66 sponsor-negative videos, weighted to
sponsor-adjacent reviews, unboxings, travel vlogs, hauls and setup
tours, including four sub-15s sponsor segments). Method and rules are
in its README. The trainer assigns those videos to train/validation
only, so the held-out test split above is unchanged, every category
keeps its own per-category model and threshold/gate in the exported
format, and `TrainedModels`/`AiLabelCache` keep keying behaviour per
category.

## Verify (this module only)
```
./gradlew :youpipe:compileDevKotlin -PformFactor=phone
./gradlew :youpipe:lint :youpipe:lintVitalRelease -PformFactor=phone
./gradlew :youpipe:testDevUnitTest -PformFactor=phone
./gradlew :youpipe:compileReleaseKotlin -PformFactor=tv
./gradlew checkMetadata -PformFactor=phone
```
