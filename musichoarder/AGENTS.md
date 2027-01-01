# AGENTS.md — musichoarder/ (':musichoarder')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `musichoarder/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> musichoarder (release by default)._
- Gradle: :musichoarder / dir: musichoarder/
- Package roots present: ui, data, domain, platform, network, intents, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:network, :library:image, :library:log, :library:room, :library:xr, DataStore, kotlinx-serialization-json
- Metadata: metadata_data/musichoarder.md (present)
- Rust: no / screenshotTest: yes (phone + large-tablet + translate)

## Overview
**Purpose:** High-performance pure-Kotlin bulk YouTube Music downloader and lossless audio metadata tagger saving `.m4a` and `.opus` files straight into Android's `Music/` folder via MediaStore so **MA Music** indexes them automatically.

**Key features:**
- **YouTube Music (`WEB_REMIX`) discovery & bulk URL ingestion (`network/YtMusicClient`, `domain/YtMusicJsonParser`, `domain/YtMusicUrlParser`):** search Songs, Albums, Playlists, and Artists; browse full Album, Playlist (with continuation pagination for 200+ tracks), and Artist pages; paste single or bulk multi-line YouTube / YouTube Music URLs or share links directly via `ACTION_SEND` (`intents/HoarderLaunchIntent`).
- **Low-latency stream resolution & DASH chunked downloads (`network/YtAudioResolver`, `network/ChunkedStreamDownloader`, `domain/ChunkRangePlanner`):** queries `ANDROID_VR` -> `IOS` -> `TVHTML5` -> cached-`base.js` `WEB` for direct adaptive audio (`itag 141/140` M4A AAC or `itag 251` Opus), downloads in 2 MiB `&range=start-end` chunks with per-chunk exponential retry to bypass `googlevideo.com` single-GET throttling, pipelines lookahead resolve/artwork/lyrics across upcoming queued tracks, and deduplicates album cover art fetches via `domain/ArtworkMemoryCache`.
- **Concurrent background queue (`platform/BulkDownloader`, `service/HoardService`, `data/DownloadQueueDb`):** Room 3 persistent queue (`Queued`, `Downloading`, `Tagging`, `Done`, `Failed`, `Paused`) with `1..6` (default `4`) simultaneous coroutine workers via `Semaphore`, foreground `dataSync` notification, pause/resume/cancel/retry, and duplicate skipping across Room + MediaStore.
- **Pure-Kotlin lossless taggers (`domain/Mp4AtomTagger`, `domain/WebmOpusDemuxer`, `domain/OggOpusTagger`):**
  - M4A: rewrites `moov -> udta -> meta -> ilst` (`©nam`, `©ART`, `aART`, `©alb`, `trkn`, `disk`, `©day`, `©gen`, `©lyr`, `covr`, `©cmt`) with accurate `stco`/`co64` chunk-offset relocation for both `moov`-before-`mdat` and `mdat`-before-`moov` layouts.
  - Opus: demuxes WebM (`itag 251`) and muxes RFC 7845 Ogg Opus (`OpusHead` + multi-page `OpusTags` + base64 `METADATA_BLOCK_PICTURE` + RFC 3533 Ogg CRC-32).
- **Direct MediaStore library writer & inline Tag Editor (`platform/MusicLibraryWriter`, `ui/dialogs/TagEditorDialog`):** writes atomically (`IS_PENDING`) into `Music/<Artist>/<Album>/<NN> - <Title>.<ext>` (configurable folder layout) and supports in-place lossless re-tagging from the Library tab.

## Architecture / data-flow
`ui/` tabs (`Discover`, `Queue`, `Library`, `Settings`) + `CollectionDetailScreen` + `DialogPage()` dialogs → `platform/HoarderViewModel` (`dispatch(HoarderAction)`) → `data/HoarderRepository` (Room 3 via `:library:room` + `MusicHoarderPrefs`) + `service/HoardService` / `platform/BulkDownloader` → `network/Networking` (`NetworkClient`, OS-enforced `TrustTier.FIRST_PARTY`) and `platform/MusicLibraryWriter` (MediaStore). Startup holds `Route.Loading` via `rememberLoadingNavBackStack` until initial Room state emits (`hasLoaded`), then resolves in place to `Route.Discover`.

## Android XR (same APK on headsets)
`MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost` inside `OfflineAware`.

## Key files
### Root — entry + navigation
- com/vayunmathur/musichoarder/MainActivity.kt
- com/vayunmathur/musichoarder/Route.kt
- com/vayunmathur/musichoarder/Navigation.kt
### domain/ — pure models, parsers, chunk math, cache, binary taggers (no Android imports)
- com/vayunmathur/musichoarder/domain/HoarderModels.kt
- com/vayunmathur/musichoarder/domain/YtMusicUrlParser.kt
- com/vayunmathur/musichoarder/domain/YtMusicJsonExtractors.kt
- com/vayunmathur/musichoarder/domain/YtMusicJsonParser.kt
- com/vayunmathur/musichoarder/domain/LibraryPathPlanner.kt
- com/vayunmathur/musichoarder/domain/ChunkRangePlanner.kt
- com/vayunmathur/musichoarder/domain/ArtworkMemoryCache.kt
- com/vayunmathur/musichoarder/domain/JsCipherSolver.kt
- com/vayunmathur/musichoarder/domain/Mp4AtomTagger.kt
- com/vayunmathur/musichoarder/domain/WebmOpusDemuxer.kt
- com/vayunmathur/musichoarder/domain/OggOpusTagger.kt
### network/ — single public networking entry point
- com/vayunmathur/musichoarder/network/Networking.kt
- com/vayunmathur/musichoarder/network/YtMusicClient.kt
- com/vayunmathur/musichoarder/network/YtAudioResolver.kt
- com/vayunmathur/musichoarder/network/ChunkedStreamDownloader.kt
### data/ — Room 3 queue DB, prefs, repository
- com/vayunmathur/musichoarder/data/DownloadQueueDb.kt
- com/vayunmathur/musichoarder/data/QueueTrackDao.kt
- com/vayunmathur/musichoarder/data/MusicHoarderPrefs.kt
- com/vayunmathur/musichoarder/data/HoarderRepository.kt
### intents/ + platform/ + service/
- com/vayunmathur/musichoarder/intents/HoarderLaunchIntent.kt
- com/vayunmathur/musichoarder/platform/MusicLibraryWriter.kt
- com/vayunmathur/musichoarder/platform/BulkDownloader.kt
- com/vayunmathur/musichoarder/platform/HoarderUiContract.kt
- com/vayunmathur/musichoarder/platform/HoarderViewModel.kt
- com/vayunmathur/musichoarder/service/HoardService.kt
### ui/ — tabs, detail, settings, components, dialogs
- com/vayunmathur/musichoarder/ui/HoarderNavEntries.kt
- com/vayunmathur/musichoarder/ui/HoarderTabsScreen.kt
- com/vayunmathur/musichoarder/ui/HoarderLoadingScreen.kt
- com/vayunmathur/musichoarder/ui/HoarderDetailPlaceholder.kt
- com/vayunmathur/musichoarder/ui/DiscoverScreen.kt
- com/vayunmathur/musichoarder/ui/CollectionDetailScreen.kt
- com/vayunmathur/musichoarder/ui/QueueScreen.kt
- com/vayunmathur/musichoarder/ui/LibraryScreen.kt
- com/vayunmathur/musichoarder/ui/SettingsScreen.kt
- com/vayunmathur/musichoarder/ui/components/TrackArtwork.kt
- com/vayunmathur/musichoarder/ui/components/SearchResultRow.kt
- com/vayunmathur/musichoarder/ui/components/QueueTrackRow.kt
- com/vayunmathur/musichoarder/ui/components/LibraryTrackRow.kt
- com/vayunmathur/musichoarder/ui/dialogs/PasteUrlDialog.kt
- com/vayunmathur/musichoarder/ui/dialogs/TagEditorDialog.kt
- com/vayunmathur/musichoarder/ui/dialogs/ClearCompletedDialog.kt

## Verify (this module only)
```
./gradlew :musichoarder:metadata -PformFactor=phone
./gradlew :musichoarder:testDevUnitTest :musichoarder:compileDevAndroidTestKotlin :musichoarder:lint :musichoarder:lintVitalRelease :musichoarder:detekt :musichoarder:ktlintCheck :checkMetadata -PformFactor=phone
```
