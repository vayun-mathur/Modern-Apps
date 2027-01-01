# AGENTS.md — podcasts/ (':podcasts')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `podcasts/` + allowed shared modules. Do not root-scan.

_Install: ./install <device> podcasts (release by default)._
- Gradle: :podcasts / dir: podcasts/
- Package roots present: ui, data, domain, platform, network, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:network, :library:format, :library:image, :library:media, :library:room, :library:xr, Media3 (ExoPlayer + Session), DataStore
- Metadata: metadata_data/podcasts.md (present)
- Rust: no / screenshotTest: yes (phone + large-tablet + translate)

## Overview
**Purpose:** Podcasts and local Audiobooks player. Podcast browsing, discovery, and catalog feed sync talk exclusively to our first-party static dataset on R2 (`https://static.maproj.org/podcasts/v1/`) over `NetworkClient` (OS-enforced `TrustTier.FIRST_PARTY`); no third-party podcast directory API (Apple/iTunes/PodcastIndex) is ever called from the device. Local audiobooks (`.m4b`, `.mp3`, `.ogg`, `.opus`, `.flac`) are 100% offline via SAF import. Users may optionally add a private RSS/Atom URL or import/export OPML 2.0 subscriptions.

**Key features:**
- **First-party podcast catalog & feeds:** conditional GET (`If-None-Match` / `If-Modified-Since`) against `https://static.maproj.org/podcasts/v1/catalog.json` (validators stored in non-backed-up `podcasts_catalog_cache` DataStore; ignored when Room is empty), per-show feeds at `feeds/{id}.json`, category filtering, and pull-to-refresh via `AppScaffold`. When the static dataset is unreachable or not yet published, cached shows remain visible with an honest offline notice.
- **Offline 853k-feed FTS5 search directory:** optional downloadable SQLite + FTS5 index (`https://static.maproj.org/podcasts/v1/search-manifest.json` + `podcasts_search.db.gz`) streamed via `Networking.downloadSearchIndex` (strictly OS-pinned to `static.maproj.org` via `network_security_config.xml`, SHA-256 verified, decompressed via stdlib `GZIPInputStream`, atomically swapped into `filesDir/search_index/podcasts_search.db`) and queried strictly read-only by `platform/OfflineCatalogIndex` across title, author, description, and category. Managed via `ui/components/OfflineSearchBanner` in Discover and the Offline search directory section in `SettingsScreen`.
- **Optional private RSS/Atom & OPML:** pure Kotlin XML parser (`domain/RssPodcastParser`) supporting RSS 2.0, Atom 1.0, iTunes tags, Podcasting 2.0 JSON Chapters (`domain/ChaptersParser`), and Podlove Simple Chapters (`psc:chapters`), plus OPML 1.0/2.0 import and OPML 2.0 export (`domain/OpmlParser`).
- **Inbox, Up Next queue & Offline Downloads:** unified Latest inbox (All/Unplayed/Downloaded filters + search), Up Next queue with reordering and clear, and app-private audio downloads (`files/podcast_downloads/`, staged `.part` writes via `Networking.downloadAudioToFile`) with progress bars and optional auto-delete when played.
- **Local Audiobooks:** SAF single-file and folder tree import (`platform/AudiobookImporter`), embedded metadata and artwork via `MediaMetadataRetriever`, embedded `.m4b` Nero `chpl` and QuickTime text chapter track parsing (`domain/Mp4ChapterParser`), exact resume position, per-book playback speed, and timestamped bookmarks with notes.
- **Full Media3 Player & Android Auto:** `service/PodcastPlaybackService` (`MediaLibraryService` + `ExoPlayer` with speech audio attributes, browsable `service/PodcastLibraryTree` exposing Latest Episodes / Shows / Downloads / Audiobooks / Queue with `MediaConstants` grid/list/download extras, and custom 15s-back / 30s-forward / playback-speed actions) bound by `platform/PlaybackController`, docked `MiniPlayerBar`, full `NowPlayingScreen`, pitch-corrected speed (`0.5×`–`3.0×`), sleep timer (`5/15/30/45/60 min` / `End of episode`), chapters dialog, and bookmarks dialog.

## First-Party Static Dataset Contract (`https://static.maproj.org/podcasts/v1/`)
Parsed by `domain/ServerCatalogParser.kt` (all timestamps accept ISO-8601 strings or epoch seconds/millis; unknown keys are ignored).

### 1. `https://static.maproj.org/podcasts/v1/catalog.json`
```json
{
  "generated_at": "2026-12-27T12:00:00Z",
  "categories": [
    { "id": "technology", "name": "Technology", "show_count": 420 }
  ],
  "shows": [
    {
      "id": "99pi",
      "title": "99% Invisible",
      "author": "Roman Mars",
      "description": "Design and architecture in everyday life.",
      "artwork_url": "https://static.maproj.org/podcasts/v1/art/99pi.jpg",
      "categories": ["Design", "Society & Culture"],
      "language": "en",
      "feed_url": "https://static.maproj.org/podcasts/v1/feeds/99pi.json",
      "latest_episode_at": "2026-12-26T18:00:00Z",
      "episode_count": 580
    }
  ]
}
```
- `feed_url` is optional; when omitted, the client resolves `https://static.maproj.org/podcasts/v1/feeds/{id}.json`.
- `categories` is optional; when omitted, the client derives categories from `shows[*].categories`.

### 2. `https://static.maproj.org/podcasts/v1/categories.json`
```json
{
  "generated_at": "2026-12-27T12:00:00Z",
  "categories": [
    { "id": "technology", "name": "Technology", "show_count": 420 }
  ]
}
```

### 3. `https://static.maproj.org/podcasts/v1/feeds/{id}.json`
```json
{
  "generated_at": "2026-12-27T12:00:00Z",
  "show": {
    "id": "99pi",
    "title": "99% Invisible",
    "author": "Roman Mars",
    "description": "Design and architecture in everyday life.",
    "artwork_url": "https://static.maproj.org/podcasts/v1/art/99pi.jpg",
    "categories": ["Design"],
    "language": "en"
  },
  "episodes": [
    {
      "id": "ep-601",
      "title": "The Hidden Grid",
      "description": "Episode show notes (plain text or HTML).",
      "audio_url": "https://cdn.example.com/ep-601.mp3",
      "audio_mime": "audio/mpeg",
      "file_size_bytes": 42150000,
      "artwork_url": "https://static.maproj.org/podcasts/v1/art/99pi-601.jpg",
      "published_at": "2026-12-26T18:00:00Z",
      "duration_ms": 2415000,
      "episode_number": 601,
      "season_number": 12,
      "chapters_url": "https://cdn.example.com/ep-601.chapters.json",
      "chapters": [
        { "title": "Intro", "start_ms": 0, "end_ms": 180000, "url": null, "image_url": null }
      ]
    }
  ]
}
```
- `duration_ms` also accepts `duration_sec` (integer seconds) or `duration` (`"HH:MM:SS"`).
- `chapters` entries accept `start_ms` or `start_sec`.

### 4. `https://static.maproj.org/podcasts/v1/latest.json`
```json
{
  "generated_at": "2026-12-27T12:00:00Z",
  "episodes": [
    {
      "show_id": "99pi",
      "id": "ep-601",
      "title": "The Hidden Grid",
      "audio_url": "https://cdn.example.com/ep-601.mp3",
      "published_at": "2026-12-26T18:00:00Z",
      "duration_ms": 2415000
    }
  ]
}
```

### 5. `https://static.maproj.org/podcasts/v1/search-manifest.json` + `podcasts_search.db.gz`
```json
{
  "version": "20261227",
  "url": "https://static.maproj.org/podcasts/v1/podcasts_search.db.gz",
  "sha256": "<64-hex-sha256-of-gzip>",
  "size_bytes": 361612182,
  "feed_count": 853813
}
```
- The gzip archive decompresses into a read-only SQLite + FTS5 database at `filesDir/search_index/podcasts_search.db` containing `feeds(id, rank, title, author, description, url, image_url, language, categories, episode_count, newest_pub, popularity, itunes_id, explicit, guid)` and `feeds_fts(title, author, description, categories, content='feeds', content_rowid='id', tokenize='porter unicode61')`.

## Architecture / data-flow
`ui/` tabs + detail + dialogs → `platform/PodcastsViewModel` (`dispatch(PodcastAction)`) → `data/PodcastsRepository` + `data/PodcastsLibraryStore` (Room 3 via `:library:room`) + `data/PodcastsPrefs` + `platform/PlaybackController` → `service/PodcastPlaybackService` (Media3) and `network/Networking` (`NetworkClient` + `StaticMirror`, OS-enforced `network_security_config.xml`). Startup holds `Route.Loading` via `rememberLoadingNavBackStack` until the initial Room snapshot emits (`hasLoaded`), then resolves in place to `Route.Latest`. All dialogs are `Route` destinations with `DialogPage()` metadata.

## Android XR (same APK on headsets)
`MainActivity.Content` wraps `Navigation` in `:library:xr`'s `SpatialAppHost` inside `OfflineAware`.

## Key files
### Root — entry + navigation
- com/vayunmathur/podcasts/MainActivity.kt
- com/vayunmathur/podcasts/Route.kt
- com/vayunmathur/podcasts/Navigation.kt
### domain/ — pure parsers and playback rules (no Android imports)
- com/vayunmathur/podcasts/domain/PodcastModels.kt
- com/vayunmathur/podcasts/domain/DateParsing.kt
- com/vayunmathur/podcasts/domain/PlaybackDomain.kt
- com/vayunmathur/podcasts/domain/ChaptersParser.kt
- com/vayunmathur/podcasts/domain/Mp4ChapterParser.kt
- com/vayunmathur/podcasts/domain/RssPodcastParser.kt
- com/vayunmathur/podcasts/domain/OpmlParser.kt
- com/vayunmathur/podcasts/domain/ServerCatalogParser.kt
### network/ — single networking entry point
- com/vayunmathur/podcasts/network/Networking.kt
- com/vayunmathur/podcasts/network/SearchIndexStaging.kt
### data/ — Room 3 database, prefs, download store
- com/vayunmathur/podcasts/data/PodcastsDatabase.kt
- com/vayunmathur/podcasts/data/PodcastsDao.kt
- com/vayunmathur/podcasts/data/PodcastsPrefs.kt
- com/vayunmathur/podcasts/data/EpisodeDownloadStore.kt
- com/vayunmathur/podcasts/data/PodcastsLibraryStore.kt
- com/vayunmathur/podcasts/data/PodcastsRepository.kt
### service/ + platform/ — Media3 playback & Auto browse tree, SAF importer, offline FTS5 index, ViewModel
- com/vayunmathur/podcasts/service/PodcastPlaybackService.kt
- com/vayunmathur/podcasts/service/PodcastLibraryTree.kt
- com/vayunmathur/podcasts/service/PodcastLibraryMediaItems.kt
- com/vayunmathur/podcasts/platform/PlaybackController.kt
- com/vayunmathur/podcasts/platform/AudiobookImporter.kt
- com/vayunmathur/podcasts/platform/OfflineCatalogIndex.kt
- com/vayunmathur/podcasts/platform/SearchIndexSyncOps.kt
- com/vayunmathur/podcasts/platform/PodcastsUiContract.kt
- com/vayunmathur/podcasts/platform/PodcastsViewModel.kt
- com/vayunmathur/podcasts/platform/PodcastsViewModelHelpers.kt
### ui/ — tabs, details, player, settings, components, dialogs
- com/vayunmathur/podcasts/ui/PodcastsNavEntries.kt
- com/vayunmathur/podcasts/ui/PodcastsTabsScreen.kt
- com/vayunmathur/podcasts/ui/PodcastsLoadingScreen.kt
- com/vayunmathur/podcasts/ui/PodcastsDetailPlaceholder.kt
- com/vayunmathur/podcasts/ui/LatestScreen.kt
- com/vayunmathur/podcasts/ui/ShowsScreen.kt
- com/vayunmathur/podcasts/ui/QueueScreen.kt
- com/vayunmathur/podcasts/ui/AudiobooksScreen.kt
- com/vayunmathur/podcasts/ui/DownloadsScreen.kt
- com/vayunmathur/podcasts/ui/ShowDetailScreen.kt
- com/vayunmathur/podcasts/ui/EpisodeDetailScreen.kt
- com/vayunmathur/podcasts/ui/AudiobookDetailScreen.kt
- com/vayunmathur/podcasts/ui/NowPlayingScreen.kt
- com/vayunmathur/podcasts/ui/SettingsScreen.kt
- com/vayunmathur/podcasts/ui/components/PodcastArtwork.kt
- com/vayunmathur/podcasts/ui/components/MiniPlayerBar.kt
- com/vayunmathur/podcasts/ui/components/OfflineSearchBanner.kt
- com/vayunmathur/podcasts/ui/components/EpisodeRow.kt
- com/vayunmathur/podcasts/ui/components/ShowRow.kt
- com/vayunmathur/podcasts/ui/components/AudiobookRow.kt
- com/vayunmathur/podcasts/ui/dialogs/SubscribeRssDialog.kt
- com/vayunmathur/podcasts/ui/dialogs/PlaybackSpeedDialog.kt
- com/vayunmathur/podcasts/ui/dialogs/SleepTimerDialog.kt
- com/vayunmathur/podcasts/ui/dialogs/ChaptersDialog.kt
- com/vayunmathur/podcasts/ui/dialogs/BookmarksDialog.kt
- com/vayunmathur/podcasts/ui/dialogs/AddBookmarkDialog.kt

## Gotchas
- `PodcastsPrefs` splits user settings (`podcasts.preferences_pb`, backed up) from catalog HTTP validators (`podcasts_catalog_cache.preferences_pb`, excluded from backup) so a restored device never skips its first catalog sync.
- `Networking` sends no `User-Agent` header on any request.
- `Route.Loading`, every tab, every detail screen, and every `DialogPage()` route has a screenshot capture in `src/screenshotTest/`; run `./gradlew :podcasts:metadata -PformFactor=phone` after UI or string changes.

## Verify (this module only)
```
./gradlew :podcasts:metadata -PformFactor=phone
./gradlew :podcasts:testDevUnitTest :podcasts:compileDevAndroidTestKotlin :podcasts:lint :podcasts:lintVitalRelease :podcasts:detekt :podcasts:ktlintCheck -PformFactor=phone
```
