package com.vayunmathur.music.sync

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageRequest
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.platform.PlaybackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for [WearMusicSync]:
 * - Bug 1: MediaController calls wait for player.filterNotNull() and dispatch on Main,
 *          PLAY_TRACKS handles deleted earlier tracks, sourceId/sourceName passed, monotonic AtomicLong gen
 * - Bug 4: buildPlaybackStateFromPlayer populates trackId, album, duration, position, bounded queue
 * - Bug 5: opId deduplication, blank CREATE_PLAYLIST rejection, immediate playlist page publish
 * - Bug 6: awaitConnectedAndPublish waits for bind/connect and suspends through publish
 * - Bug 8: wearAlbumArtistName matches phone Album display
 */
@RunWith(RobolectricTestRunner::class)
class WearMusicSyncTest {

    private fun song(
        id: Long,
        title: String = "Song $id",
        artist: String = "Artist",
        artistId: Long = 1L,
        album: String = "Album",
        albumId: Long = 10L,
        disc: Int = 1,
        track: Int = id.toInt(),
    ) = Music(
        id = id,
        title = title,
        artist = artist,
        artistId = artistId,
        album = album,
        albumId = albumId,
        uri = "content://media/$id",
        duration = 180_000L,
        trackNumber = track,
        year = 2024,
        discNumber = disc,
    )

    private fun fakePlayer(
        items: List<MediaItem> = emptyList(),
        currentIndex: Int = 0,
        playing: Boolean = false,
        positionMs: Long = 0L,
        durationMs: Long = 180_000L,
        shuffle: Boolean = false,
        repeatMode: Int = Player.REPEAT_MODE_OFF,
        looper: Looper = Looper.getMainLooper(),
    ): Player = object : SimpleBasePlayer(looper) {
        override fun getState(): State {
            val builder = State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                .setPlayWhenReady(playing, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackState(if (items.isEmpty()) STATE_IDLE else STATE_READY)
                .setShuffleModeEnabled(shuffle)
                .setRepeatMode(repeatMode)
            if (items.isNotEmpty()) {
                val itemData = items.mapIndexed { idx, mediaItem ->
                    MediaItemData.Builder(idx)
                        .setMediaItem(mediaItem)
                        .setDurationUs(durationMs * 1_000L)
                        .build()
                }
                builder.setPlaylist(itemData)
                builder.setCurrentMediaItemIndex(currentIndex.coerceIn(0, items.lastIndex))
                builder.setContentPositionMs(positionMs)
            }
            return builder.build()
        }
    }

    private fun mediaItem(id: Long, title: String, artist: String, album: String): MediaItem =
        MediaItem.Builder()
            .setMediaId(id.toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .build(),
            )
            .build()

    @Test
    fun executePlaybackOpAwaitsPlayerAndDispatchesOnMainThread() = runBlocking(Dispatchers.IO) {
        val fakeMainThread = HandlerThread("fake-main-looper").apply { start() }
        val fakeMainDispatcher = Handler(fakeMainThread.looper).asCoroutineDispatcher("fake-main-looper")
        try {
            val playerFlow = MutableStateFlow<Player?>(null)
            var calledOnThread: Thread? = null
            var seekedTo: Long? = null
            val controller = object : WearPlaybackController {
                override val playerFlow: Flow<Player?> = playerFlow
                override fun playSong(songs: List<Music>, startWithIndex: Int, sourceId: String?, sourceName: String?) {
                    calledOnThread = Thread.currentThread()
                }
                override fun playShuffled(songs: List<Music>, sourceId: String?, sourceName: String?) {
                    calledOnThread = Thread.currentThread()
                }
                override fun togglePlayPause() {
                    calledOnThread = Thread.currentThread()
                }
                override fun seekTo(pos: Long) {
                    calledOnThread = Thread.currentThread()
                    seekedTo = pos
                }
                override fun skipNext() {
                    calledOnThread = Thread.currentThread()
                }
                override fun skipPrevious() {
                    calledOnThread = Thread.currentThread()
                }
                override fun toggleShuffle() {
                    calledOnThread = Thread.currentThread()
                }
                override fun toggleRepeat() {
                    calledOnThread = Thread.currentThread()
                }
            }

            val dedupe = WearOpDeduplicator()
            val pendingJob = async(Dispatchers.IO) {
                WearMusicSync.executePlaybackOp(
                    op = WearMusicOp(WearOpKind.SEEK, positionMs = 500_000L, opId = "seek-1"),
                    controller = controller,
                    deduplicator = dedupe,
                    mainDispatcher = fakeMainDispatcher,
                    playerReadyTimeoutMs = 2_000L,
                )
            }
            // Emit player asynchronously after op started waiting (bound to fakeMainThread's Looper).
            delay(50L)
            playerFlow.value = fakePlayer(
                items = listOf(mediaItem(1L, "Track 1", "Art", "Alb")),
                durationMs = 200_000L,
                looper = fakeMainThread.looper,
            )

            assertTrue(pendingJob.await())
            assertEquals(fakeMainThread.looper.thread, calledOnThread)
            // Seek clamped to player duration.
            assertEquals(200_000L, seekedTo)

            // Duplicate opId is not executed a second time; triggers onDuplicate.
            var duplicateCount = 0
            calledOnThread = null
            val second = WearMusicSync.executePlaybackOp(
                op = WearMusicOp(WearOpKind.SEEK, positionMs = 500_000L, opId = "seek-1"),
                controller = controller,
                deduplicator = dedupe,
                onDuplicate = { duplicateCount++ },
                mainDispatcher = fakeMainDispatcher,
            )
            assertFalse(second)
            assertEquals(1, duplicateCount)
            assertNull(calledOnThread)
        } finally {
            fakeMainThread.quitSafely()
        }
    }

    @Test
    fun executePlaybackOpPassesSourceForAlbumArtistAndPlaylist() = runBlocking {
        val playerFlow = MutableStateFlow<Player?>(fakePlayer())
        val calls = mutableListOf<Triple<List<Long>, String?, String?>>()
        val controller = object : WearPlaybackController {
            override val playerFlow: Flow<Player?> = playerFlow
            override fun playSong(songs: List<Music>, startWithIndex: Int, sourceId: String?, sourceName: String?) {
                calls += Triple(songs.map { it.id }, sourceId, sourceName)
            }
            override fun playShuffled(songs: List<Music>, sourceId: String?, sourceName: String?) = Unit
            override fun togglePlayPause() = Unit
            override fun seekTo(pos: Long) = Unit
            override fun skipNext() = Unit
            override fun skipPrevious() = Unit
            override fun toggleShuffle() = Unit
            override fun toggleRepeat() = Unit
        }
        val tracks = listOf(song(1L, albumId = 7L, artistId = 3L), song(2L, albumId = 7L, artistId = 3L))
        val dedupe = WearOpDeduplicator()

        WearMusicSync.executePlaybackOp(
            op = WearMusicOp(WearOpKind.PLAY_ALBUM, entityId = 7L, opId = "a1"),
            controller = controller,
            deduplicator = dedupe,
            loadTracks = { tracks },
            loadAlbumName = { "Northbound" },
            mainDispatcher = Dispatchers.Unconfined,
        )
        WearMusicSync.executePlaybackOp(
            op = WearMusicOp(WearOpKind.PLAY_ARTIST, entityId = 3L, opId = "r1"),
            controller = controller,
            deduplicator = dedupe,
            loadTracks = { tracks },
            loadArtistName = { "Ana Sol" },
            mainDispatcher = Dispatchers.Unconfined,
        )
        WearMusicSync.executePlaybackOp(
            op = WearMusicOp(WearOpKind.PLAY_PLAYLIST, entityId = 9L, opId = "p1"),
            controller = controller,
            deduplicator = dedupe,
            loadTracks = { tracks },
            loadPlaylist = { listOf(2L, 1L) to "Road Trip" },
            mainDispatcher = Dispatchers.Unconfined,
        )

        val expected: List<Triple<List<Long>, String?, String?>> = listOf(
            Triple(listOf(1L, 2L), PlaybackSource.Album(7L).id, "Northbound"),
            Triple(listOf(1L, 2L), PlaybackSource.Artist(3L).id, "Ana Sol"),
            Triple(listOf(2L, 1L), PlaybackSource.Playlist(9L).id, "Road Trip"),
        )
        assertEquals(expected, calls)
    }

    @Test
    fun resolvePlayTracksPreservesTargetWhenEarlierTrackWasDeleted() {
        val byId = listOf(song(20L), song(30L)).associateBy { it.id }
        // Track 10 was deleted before tap arrived; user tapped index 2 (track 30).
        val (songs, index) = WearMusicSync.resolvePlayTracks(
            trackIds = listOf(10L, 20L, 30L),
            startIndex = 2,
            byId = byId,
        )
        assertEquals(listOf(20L, 30L), songs.map { it.id })
        assertEquals(1, index)
        assertEquals(30L, songs[index].id)
    }

    @Test
    fun resolvePlayTracksPreservesRepeatedTrackPosition() {
        val byId = listOf(song(10L), song(30L)).associateBy { it.id }
        // Playlist had [10, 20, 10]; track 20 deleted; user tapped second 10 at index 2.
        val (songs, index) = WearMusicSync.resolvePlayTracks(
            trackIds = listOf(10L, 20L, 10L),
            startIndex = 2,
            byId = byId,
        )
        assertEquals(listOf(10L, 10L), songs.map { it.id })
        assertEquals(1, index)
    }

    @Test
    fun nextGenerationIsMonotonicWithEpochMillis() {
        val g1 = WearMusicSync.nextGeneration(nowMs = 1_700_000_000_000L)
        val g2 = WearMusicSync.nextGeneration(nowMs = 1_700_000_000_000L)
        val g3 = WearMusicSync.nextGeneration(nowMs = 1_600_000_000_000L)
        assertTrue(g2 > g1)
        assertTrue(g3 > g2)
    }

    @Test
    fun buildPlaybackStatePopulatesTrackIdAlbumDurationAndBoundedQueue() {
        val total = 70
        val items = (1..total).map { i ->
            mediaItem(i.toLong(), "Track $i", "Artist $i", "Album $i")
        }
        val player = fakePlayer(
            items = items,
            currentIndex = 40,
            playing = true,
            positionMs = 62_000L,
            durationMs = 214_000L,
            shuffle = true,
            repeatMode = Player.REPEAT_MODE_ALL,
        )
        val state = WearMusicSync.buildPlaybackStateFromPlayer(
            player = player,
            sourceName = "Album 41",
            nowMs = 1_700_000_123_000L,
        )
        assertEquals(41L, state.trackId)
        assertEquals("Track 41", state.title)
        assertEquals("Artist 41", state.artist)
        assertEquals("Album 41", state.album)
        assertTrue(state.isPlaying)
        assertEquals(62_000L, state.positionMs)
        assertEquals(214_000L, state.durationMs)
        assertTrue(state.shuffle)
        assertEquals(Player.REPEAT_MODE_ALL, state.repeatMode)
        assertEquals("Album 41", state.sourceName)
        assertEquals(1_700_000_123_000L, state.positionUpdatedAtMs)
        assertEquals(50, state.queue.size)
        assertTrue(state.queueIndex in state.queue.indices)
        assertEquals(41L, state.queue[state.queueIndex].id)
        assertTrue(state.queue[state.queueIndex].isPlaying)
    }

    @Test
    fun executeLibraryOpDeduplicatesCreatePlaylistAndPublishesSnapshot() = runBlocking {
        val playlists = mutableListOf<Playlist>()
        val published = mutableListOf<WearPageRequest>()
        val dedupe = WearOpDeduplicator()

        // Blank playlist rejected cleanly.
        assertFalse(
            WearMusicSync.executeLibraryOp(
                op = WearMusicOp(WearOpKind.CREATE_PLAYLIST, text = "   ", opId = "blank"),
                deduplicator = dedupe,
                getPlaylists = { playlists.toList() },
                createPlaylist = { playlists += Playlist(id = playlists.size + 1L, name = it) },
                addTrackToPlaylist = { _, _ -> },
                publishPageRequest = { published += it },
            ),
        )
        assertTrue(playlists.isEmpty())
        assertTrue(published.isEmpty())

        // First CREATE_PLAYLIST creates once and publishes PLAYLISTS.
        val createOp = WearMusicOp(WearOpKind.CREATE_PLAYLIST, text = "Evening Run", opId = "create-1")
        assertTrue(
            WearMusicSync.executeLibraryOp(
                op = createOp,
                deduplicator = dedupe,
                getPlaylists = { playlists.toList() },
                createPlaylist = { playlists += Playlist(id = playlists.size + 1L, name = it) },
                addTrackToPlaylist = { _, _ -> },
                publishPageRequest = { published += it },
            ),
        )
        // Reconnect replay with same opId does not duplicate playlist, still republishes snapshot.
        assertTrue(
            WearMusicSync.executeLibraryOp(
                op = createOp,
                deduplicator = dedupe,
                getPlaylists = { playlists.toList() },
                createPlaylist = { playlists += Playlist(id = playlists.size + 1L, name = it) },
                addTrackToPlaylist = { _, _ -> },
                publishPageRequest = { published += it },
            ),
        )
        // Legacy watch replay without opId also does not duplicate same name.
        assertTrue(
            WearMusicSync.executeLibraryOp(
                op = WearMusicOp(WearOpKind.CREATE_PLAYLIST, text = "Evening Run"),
                deduplicator = dedupe,
                getPlaylists = { playlists.toList() },
                createPlaylist = { playlists += Playlist(id = playlists.size + 1L, name = it) },
                addTrackToPlaylist = { _, _ -> },
                publishPageRequest = { published += it },
            ),
        )
        assertEquals(listOf("Evening Run"), playlists.map { it.name })
        assertEquals(3, published.size)
        assertTrue(published.all { it.page == WearPageId(WearPageKey.PLAYLISTS) })

        // ADD_TO_PLAYLIST deduplicates by opId and publishes PLAYLIST_DETAIL.
        val added = mutableListOf<Pair<Long, Long>>()
        val addOp = WearMusicOp(WearOpKind.ADD_TO_PLAYLIST, trackIds = listOf(7L), entityId = 1L, opId = "add-1")
        assertTrue(
            WearMusicSync.executeLibraryOp(
                op = addOp,
                deduplicator = dedupe,
                getPlaylists = { playlists.toList() },
                createPlaylist = {},
                addTrackToPlaylist = { t, p -> added += t to p },
                publishPageRequest = { published += it },
            ),
        )
        assertTrue(
            WearMusicSync.executeLibraryOp(
                op = addOp,
                deduplicator = dedupe,
                getPlaylists = { playlists.toList() },
                createPlaylist = {},
                addTrackToPlaylist = { t, p -> added += t to p },
                publishPageRequest = { published += it },
            ),
        )
        assertEquals(listOf(7L to 1L), added)
        assertEquals(WearPageId(WearPageKey.PLAYLIST_DETAIL, entityId = 1L), published.last().page)
    }

    @Test
    fun awaitConnectedAndPublishWaitsForConnectAndStopsEarlyWhenUnavailable() = runBlocking {
        val stateFlow = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)
        var publishCompleted = false
        val job = async {
            awaitConnectedAndPublish(stateFlow, timeoutMs = 2_000L) {
                delay(30L)
                publishCompleted = true
                true
            }
        }
        delay(20L)
        stateFlow.value = WearLinkState.Connecting("Watch")
        delay(20L)
        assertFalse(publishCompleted)
        stateFlow.value = WearLinkState.Connected("Watch")

        assertTrue(job.await())
        assertTrue(publishCompleted)

        // Terminal non-connected state returns false immediately without publishing.
        var publishedWhenMissing = false
        val notInstalled = MutableStateFlow<WearLinkState>(WearLinkState.NotInstalled)
        assertFalse(
            awaitConnectedAndPublish(notInstalled, timeoutMs = 2_000L) {
                publishedWhenMissing = true
                true
            },
        )
        assertFalse(publishedWhenMissing)
    }

    @Test
    fun wearAlbumArtistNameMatchesPhoneConvention() {
        assertEquals("", WearMusicSync.wearAlbumArtistName(emptyList()))
        assertEquals("Ana Sol", WearMusicSync.wearAlbumArtistName(listOf(song(1L, artist = "Ana Sol"))))
        assertEquals(
            "Ana Sol, Field Kit",
            WearMusicSync.wearAlbumArtistName(listOf(song(1L, artist = "Ana Sol"), song(2L, artist = "Field Kit"))),
        )
        assertEquals(
            "Various Artists",
            WearMusicSync.wearAlbumArtistName(
                listOf(
                    song(1L, artist = "A"),
                    song(2L, artist = "B"),
                    song(3L, artist = "C"),
                ),
            ),
        )
    }
}
