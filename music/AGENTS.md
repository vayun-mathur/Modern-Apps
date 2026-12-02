# AGENTS.md — music/ (':music')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `music/` + allowed shared modules. Do not root-scan.

_Install: ./install music (dev by default)._
- Gradle: :music / dir: music/
- Package roots present: ui, data, platform, intents, service
- Entry files: MainActivity.kt, Route.kt, Navigation.kt
- Deps: :library:room, :library:image, :sdk:cast, :library:media
- Metadata: metadata_data/music.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline M3Y music player — local library by song/album/artist/playlist, synced lyrics from file tags, Cast to TV, Android Auto. No network permission at all.
**Key features:**
- Library scan into Room (`Music`/`Album`/`Artist`/`Playlist`) with `SyncWorker`; now-playing + queue + shuffle, wide-layout player
- Embedded + synced lyrics views; playlist CRUD as dialog routes (`CreatePlaylistDialog`, `DeletePlaylistDialog`, `RenamePlaylistDialog`, `AddToPlaylistDialog` with `DialogPage()` metadata and stateless contents under `ui/dialogs/`); audio-preview + play/search assistant intents + capped assistant reads (now-playing summary, playlist names/counts ≤10, playlist track titles ≤10, search capped at 20 hits)
- Playback in `service/PlaybackService` (local) / `CastingPlayer` (remote via `:sdk:cast`); `MusicLibraryTree` exposes the Auto tree
**Architecture / data-flow:** `ui/` tabs + now-playing → `platform/MusicViewModel` (+ `MusicUiContract`) + `platform/PlaybackManager` → `data/MusicRepository` over Room + `service/PlaybackService`; `platform/CastPlayback` + `service/CastQueue` take over when casting.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/MusicTabsScreen.kt` → `platform/PlaybackManager.kt` → `service/PlaybackService.kt` → `data/MusicRepository.kt`.
**Gotchas:**
- Playback state lives in the service, not the ViewModel — UI binds, never owns
- Cast and local are separate player paths sharing one queue model; test handoff, not just each side
- While casting, the TV plays single resources and knows no repeat/shuffle: `CastQueue` honours the phone's repeat mode on a TV `ended` (repeat-one re-offers the same track, repeat-all wraps via the local queue, shuffle order comes from the local timeline)

## Key files
### Root — entry + navigation
- com/vayunmathur/music/MainActivity.kt
- com/vayunmathur/music/Navigation.kt
- com/vayunmathur/music/Route.kt
### data/ — Room library
- com/vayunmathur/music/data/MusicDatabase.kt
- com/vayunmathur/music/data/MusicRepository.kt
- com/vayunmathur/music/data/Music.kt
- com/vayunmathur/music/data/Album.kt
- com/vayunmathur/music/data/Artist.kt
- com/vayunmathur/music/data/Playlist.kt
### platform/ — ViewModel, playback glue, lyrics
- com/vayunmathur/music/platform/MusicViewModel.kt
- com/vayunmathur/music/platform/MusicUiContract.kt
- com/vayunmathur/music/platform/PlaybackManager.kt
- com/vayunmathur/music/platform/CastPlayback.kt
- com/vayunmathur/music/platform/Lyrics.kt
- com/vayunmathur/music/platform/EmbeddedLyrics.kt
- com/vayunmathur/music/platform/SyncWorker.kt
- com/vayunmathur/music/platform/Util.kt
### service/ — playback + Auto tree + cast queue
- com/vayunmathur/music/service/PlaybackService.kt
- com/vayunmathur/music/service/MusicLibraryTree.kt
- com/vayunmathur/music/service/CastingPlayer.kt
- com/vayunmathur/music/service/CastQueue.kt
### intents/ — assistant playback IPC
- com/vayunmathur/music/intents/PlayIntent.kt
- com/vayunmathur/music/intents/SearchIntent.kt
- com/vayunmathur/music/intents/NowPlayingIntent.kt — `music_get_now_playing` (`NowPlayingData`)
- com/vayunmathur/music/intents/GetPlaylistsIntent.kt — `music_get_playlists` (names/counts, cap 10)
- com/vayunmathur/music/intents/GetPlaylistTracksIntent.kt — `music_get_playlist_tracks` (titles, cap 10)
- com/vayunmathur/music/intents/AudioPreviewActivity.kt
### ui/ + ui/components/ + ui/dialogs/ — library, player, playlists
- com/vayunmathur/music/ui/MusicTabsScreen.kt
- com/vayunmathur/music/ui/HomeScreen.kt
- com/vayunmathur/music/ui/SongsScreen.kt
- com/vayunmathur/music/ui/SongScreen.kt
- com/vayunmathur/music/ui/AlbumScreen.kt
- com/vayunmathur/music/ui/AlbumDetailScreen.kt
- com/vayunmathur/music/ui/AlbumDetailContent.kt
- com/vayunmathur/music/ui/ArtistScreen.kt
- com/vayunmathur/music/ui/ArtistDetailScreen.kt
- com/vayunmathur/music/ui/PlaylistScreen.kt
- com/vayunmathur/music/ui/PlaylistDetailScreen.kt
- com/vayunmathur/music/ui/NowPlayingScreen.kt
- com/vayunmathur/music/ui/NowPlayingColumn.kt
- com/vayunmathur/music/ui/NowPlayingQueue.kt
- com/vayunmathur/music/ui/NowPlayingWideLayout.kt
- com/vayunmathur/music/ui/LyricsView.kt
- com/vayunmathur/music/ui/components/NowPlayingBar.kt
- com/vayunmathur/music/ui/components/PlayingBottomBar.kt
- com/vayunmathur/music/ui/components/PlayShuffleRow.kt
- com/vayunmathur/music/ui/components/ShufflePlayFab.kt
- com/vayunmathur/music/ui/components/NewPlaylistFab.kt
- com/vayunmathur/music/ui/components/AddToPlaylistButton.kt
- com/vayunmathur/music/ui/components/MusicTabsBar.kt
- com/vayunmathur/music/ui/components/TrackListItem.kt
- com/vayunmathur/music/ui/AlbumsContent.kt
- com/vayunmathur/music/ui/ArtistsContent.kt
- com/vayunmathur/music/ui/PlaylistsContent.kt
- com/vayunmathur/music/ui/AlbumDetailContent.kt
- com/vayunmathur/music/ui/ArtistDetailContent.kt
- com/vayunmathur/music/ui/PlaylistDetailContent.kt
- com/vayunmathur/music/ui/dialogs/AddToPlaylistDialog.kt
- com/vayunmathur/music/ui/dialogs/AddToPlaylistDialogContent.kt
- com/vayunmathur/music/ui/dialogs/CreatePlaylistDialog.kt
- com/vayunmathur/music/ui/dialogs/DeletePlaylistDialogContent.kt
- com/vayunmathur/music/ui/dialogs/RenamePlaylistDialogContent.kt

## Verify (this module only)
```
./gradlew :music:compileDevKotlin
./gradlew :music:lint
./gradlew :music:checkMetadata
```
