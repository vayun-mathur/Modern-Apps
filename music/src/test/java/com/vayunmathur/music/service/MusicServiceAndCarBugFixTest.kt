package com.vayunmathur.music.service

import android.content.Context
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.model.PaneTemplate
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.platform.CastPlayback
import com.vayunmathur.music.service.car.MusicCarBrowseScreen
import com.vayunmathur.music.service.car.MusicCarPlaybackScreen
import com.vayunmathur.music.service.car.MusicCarState
import com.vayunmathur.music.service.car.buildLegacyPlaybackPane
import com.vayunmathur.music.ui.queueOriginSongs
import com.vayunmathur.sdk.cast.PlaybackState
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression tests for PlaybackService pagination, CastingPlayer speed/seek
 * guards, Car screen observer lifecycle / PaneTemplate action limits, and
 * NowPlayingQueue full-origin jump indices.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicServiceAndCarBugFixTest {

    @Before
    fun setUp() {
        FakeAndroidKeyStore.install()
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun carContext(apiLevel: Int): TestCarContext {
        val carContext = TestCarContext.createCarContext(context)
        val field = CarContext::class.java.getDeclaredField("mCarAppApiLevel")
        field.isAccessible = true
        field.setInt(carContext, apiLevel)
        return carContext
    }

    @Test
    fun paginateItemsSlicesPagesAndHandlesBoundsSafely() {
        val items = (1..5).map { MediaItem.Builder().setMediaId(it.toString()).build() }
        assertEquals(listOf("1", "2"), paginateItems(items, page = 0, pageSize = 2).map { it.mediaId })
        assertEquals(listOf("3", "4"), paginateItems(items, page = 1, pageSize = 2).map { it.mediaId })
        assertEquals(listOf("5"), paginateItems(items, page = 2, pageSize = 2).map { it.mediaId })
        assertEquals(emptyList(), paginateItems(items, page = 3, pageSize = 2))
        assertEquals(items.map { it.mediaId }, paginateItems(items, page = 0, pageSize = Int.MAX_VALUE).map { it.mediaId })
        assertEquals(emptyList(), paginateItems(items, page = -1, pageSize = 2))
        assertEquals(emptyList(), paginateItems(items, page = 0, pageSize = 0))
        // Overflow guard: page * pageSize overflows Int if computed in 32-bit math.
        assertEquals(emptyList(), paginateItems(items, page = 100_000, pageSize = 100_000))
    }

    @Test
    fun castingPlayerSanitizesInvalidSpeedAndHandlesWithinItemSeeks() {
        assertEquals(1f, CastingPlayer.sanitizeSpeed(0f))
        assertEquals(1f, CastingPlayer.sanitizeSpeed(-1.5f))
        assertEquals(1f, CastingPlayer.sanitizeSpeed(Float.NaN))
        assertEquals(1f, CastingPlayer.sanitizeSpeed(Float.POSITIVE_INFINITY))
        assertEquals(1.25f, CastingPlayer.sanitizeSpeed(1.25f))

        assertEquals(0L, CastingPlayer.anchoredPositionMs(-5_000L, 1f, playing = false, elapsedMs = 1_000L))
        assertEquals(1_000L, CastingPlayer.anchoredPositionMs(0L, 0f, playing = true, elapsedMs = 1_000L))

        assertTrue(CastingPlayer.isWithinCurrentItem(Player.COMMAND_SEEK_TO_DEFAULT_POSITION, 0, 0))
        assertTrue(CastingPlayer.isWithinCurrentItem(Player.COMMAND_SEEK_TO_MEDIA_ITEM, 2, 2))
        assertFalse(CastingPlayer.isWithinCurrentItem(Player.COMMAND_SEEK_TO_MEDIA_ITEM, 3, 2))
        assertTrue(CastingPlayer.isWithinCurrentItem(Player.COMMAND_SEEK_TO_PREVIOUS, 2, 2))
        assertFalse(CastingPlayer.isWithinCurrentItem(Player.COMMAND_SEEK_TO_PREVIOUS, 1, 2))

        val local = ExoPlayer.Builder(context).build()
        try {
            local.setMediaItem(MediaItem.Builder().setMediaId("1").setUri("content://media/1").build())
            val player = CastingPlayer(local)
            val tvField = CastingPlayer::class.java.getDeclaredField("tv").apply { isAccessible = true }
            tvField.set(
                player,
                CastPlayback.TvPlayback(
                    PlaybackState(positionMs = -100L, durationMs = 60_000L, playing = false, buffering = false, ended = false, speed = 0f),
                    receivedAtMs = 1_000_000L,
                ),
            )
            val getState = CastingPlayer::class.java.getDeclaredMethod("getState").apply { isAccessible = true }
            val state = getState.invoke(player) as SimpleBasePlayer.State
            assertEquals(1f, state.playbackParameters.speed)
            player.release()
        } finally {
            runCatching { local.release() }
        }
    }

    @Test
    fun carStateUnobserveRemovesObserverAndCarScreensCleanUpOnDestroy() {
        val tree = MusicLibraryTree(context)
        val carState = MusicCarState(tree)
        var calls = 0
        val observer: () -> Unit = { calls++ }
        carState.observe(observer)
        carState.notifyChanged()
        assertEquals(1, calls)
        carState.unobserve(observer)
        carState.notifyChanged()
        assertEquals(1, calls)

        val browse = MusicCarBrowseScreen(carContext(8), MusicLibraryTree.ROOT, carState)
        val playback = MusicCarPlaybackScreen(carContext(1), carState)
        val observersField = MusicCarState::class.java.getDeclaredField("observers").apply { isAccessible = true }
        val observers = observersField.get(carState) as Set<*>
        assertEquals(2, observers.size)

        (browse.lifecycle as LifecycleRegistry).apply {
            handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        (playback.lifecycle as LifecycleRegistry).apply {
            handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        assertEquals(0, observers.size)
        tree.release()
    }

    @Test
    fun legacyCarPlaybackPaneTemplateWithPrevAndNextNeverExceedsTwoPaneActions() {
        val middleTrackPlayer = object : SimpleBasePlayer(Looper.getMainLooper()) {
            override fun getState(): State {
                val items = (1..3).map { id ->
                    MediaItemData.Builder(id)
                        .setMediaItem(MediaItem.Builder().setMediaId(id.toString()).build())
                        .setDurationUs(180_000_000L)
                        .build()
                }
                return State.Builder()
                    .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                    .setPlayWhenReady(true, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    .setPlaybackState(STATE_READY)
                    .setPlaylist(items)
                    .setCurrentMediaItemIndex(1)
                    .build()
            }
        }
        assertTrue(middleTrackPlayer.hasPreviousMediaItem())
        assertTrue(middleTrackPlayer.hasNextMediaItem())

        val template = buildLegacyPlaybackPane(middleTrackPlayer)
        assertNotNull(template)
        assertEquals(2, template.pane.actions.size)
        assertEquals(1, template.actionStrip?.actions?.size)
    }

    @Test
    fun queueOriginSongsPreservesFullOriginAndOffsetForJumping() {
        fun song(id: Long, title: String) = Music(
            id = id, title = title, artist = "Artist", artistId = 1L, album = "Album",
            albumId = 21L, uri = "content://media/$id", duration = 180_000L,
            trackNumber = id.toInt(), year = 2024, discNumber = 1,
        )
        val songs = listOf(song(1L, "Alpha"), song(2L, "Beta"), song(3L, "Gamma"))
        val origin = queueOriginSongs(songs, emptyList(), sourceId = "album_21", currentSongId = 1L)
        assertEquals(listOf(2L, 3L), origin.songs.map { it.id })
        assertEquals(listOf(1L, 2L, 3L), origin.fullOrigin.map { it.id })
        assertEquals(1, origin.upcomingOffset)
        // Tapping upcoming row 0 ("Beta") resolves to index 1 in fullOrigin, keeping "Alpha" at index 0.
        assertEquals(2L, origin.fullOrigin[origin.upcomingOffset + 0].id)
        assertEquals(3L, origin.fullOrigin[origin.upcomingOffset + 1].id)
    }
}
