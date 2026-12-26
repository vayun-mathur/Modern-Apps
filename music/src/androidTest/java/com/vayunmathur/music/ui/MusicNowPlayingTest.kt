package com.vayunmathur.music.ui

import android.net.Uri
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.platform.PlaybackManager
import com.vayunmathur.music.platform.nextRepeatMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end Now Playing coverage for both the full player screen
 * (`NowPlayingScreen`) and the docked mini player bar (`NowPlayingBar`):
 * - Play/pause, skip next/previous, seek bar, shuffle toggle, full repeat
 *   cycle (OFF -> ALL -> ONE -> OFF), artwork <-> lyrics toggle, Add to
 *   Playlist trigger, Artist/Album detail links, source jump ("Go to All
 *   Songs"), active Media3 queue timeline, and mini-bar play/pause/skip/open.
 *
 * Scope note for compact `Medium_Phone` portrait:
 * - The side-by-side Queue/Lyrics segmented pane in `NowPlayingScreen` only
 *   renders on Expanded width (`isExpandedWidth()`); queue contents are
 *   verified here via the live Media3 `Player` timeline + `queueOriginSongs`
 *   and next/previous track traversal.
 * - `:music` has no equalizer, sleep timer, or phone settings page.
 */
@RunWith(AndroidJUnit4::class)
class MusicNowPlayingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val seededUris = mutableListOf<Uri>()

    @Before
    fun setup() {
        MusicE2eHarness.grantAllRequestedPermissions(instrumentation)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
    }

    @After
    fun tearDown() {
        MusicE2eHarness.pausePlaybackIfPlaying(instrumentation)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
    }

    @Test
    fun nowPlayingBarAndFullPlayer_allControlsAndNavigation_workEndToEnd() {
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TRACK_ONE,
                artist = ARTIST_NAME,
                album = ALBUM_NAME,
                trackNumber = 1,
                subdir = "NowPlaying",
            )
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TRACK_TWO,
                artist = ARTIST_NAME,
                album = ALBUM_NAME,
                trackNumber = 2,
                subdir = "NowPlaying",
            )
        MusicE2eHarness.awaitLibraryTracks(targetContext, TRACK_ONE, TRACK_TWO)

        MusicE2eHarness.launchGranted(instrumentation, device)
        val playback = PlaybackManager.getInstance(targetContext)

        // Open full player by tapping the first seeded track.
        requireNotNull(device.wait(Until.findObject(By.text(TRACK_ONE)), TIMEOUT)) {
            "first seeded track missing from Home tab"
        }.click()

        assertNotNull(
            "full player never showed Pause after tapping a track",
            device.wait(Until.findObject(By.desc(MusicE2eHarness.PAUSE_DESC)), TIMEOUT),
        )
        assertNotNull(
            "source jump button missing on full player",
            device.wait(Until.findObject(By.text(MusicE2eHarness.GO_TO_ALL_SONGS)), TIMEOUT),
        )
        assertTrue(
            "playback never entered playing state on track 1",
            MusicE2eHarness.pollUntil {
                playback.isPlaying.value &&
                    playback.currentMediaItem.value
                        ?.mediaMetadata
                        ?.title
                        ?.toString() == TRACK_ONE
            },
        )

        // Verify live Media3 queue timeline + queueOriginSongs include TRACK_TWO right after TRACK_ONE.
        assertQueueOrder(playback)

        // Lyrics toggle: tap album art -> No lyrics available -> tap again -> Album Art returns.
        requireNotNull(device.wait(Until.findObject(By.descContains(MusicE2eHarness.ALBUM_ART_DESC)), TIMEOUT)) {
            "album art card missing in full player"
        }.click()
        val noLyrics = device.wait(Until.findObject(By.text(MusicE2eHarness.NO_LYRICS_AVAILABLE)), TIMEOUT)
        assertNotNull("lyrics view never opened after tapping album art", noLyrics)
        noLyrics!!.click()
        assertTrue(
            "lyrics view stayed open after toggling back to album art",
            device.wait(Until.gone(By.text(MusicE2eHarness.NO_LYRICS_AVAILABLE)), TIMEOUT),
        )
        assertNotNull(
            "album art card did not return after toggling lyrics off",
            device.wait(Until.findObject(By.descContains(MusicE2eHarness.ALBUM_ART_DESC)), TIMEOUT),
        )

        // Add to Playlist button inside full player opens dialog and Cancel dismisses cleanly.
        requireNotNull(device.wait(Until.findObject(By.descContains(MusicE2eHarness.ADD_TO_PLAYLIST_DESC)), TIMEOUT)) {
            "Add to Playlist button missing in full player"
        }.click()
        assertNotNull(
            "Add to Playlist dialog never opened from full player",
            device.wait(Until.findObject(By.text(MusicE2eHarness.ADD_TO_PLAYLIST_TITLE)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.CANCEL_BUTTON)), TIMEOUT)) {
            "Cancel button missing in Add to Playlist dialog"
        }.click()
        assertTrue(
            "Add to Playlist dialog stayed open after Cancel",
            device.wait(Until.gone(By.text(MusicE2eHarness.ADD_TO_PLAYLIST_TITLE)), TIMEOUT),
        )

        // Seek slider interaction moves playback position past the start of the track.
        assertTrue(
            "duration never resolved for seek check",
            MusicE2eHarness.pollUntil { playback.duration.value > 10_000L },
        )
        val slider = device.wait(Until.findObject(By.desc(MusicE2eHarness.SEEK_BAR_DESC)), TIMEOUT)
        assertNotNull("seek slider missing in full player", slider)
        val bounds = slider!!.visibleBounds
        device.click(bounds.left + (bounds.width() * 3) / 4, bounds.centerY())
        assertTrue(
            "seek slider tap never advanced position (pos=${playback.currentPosition.value})",
            MusicE2eHarness.pollUntil { playback.currentPosition.value > 10_000L },
        )

        // Repeat button cycles through all three modes (OFF -> ALL -> ONE -> OFF) and updates icon desc.
        verifyRepeatCycle(playback)

        // Shuffle toggle flips on and back off so subsequent skip-next/previous stays deterministic.
        val initialShuffle = playback.shuffleMode.value
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.SHUFFLE_DESC)), TIMEOUT)) {
            "Shuffle button missing in full player"
        }.click()
        assertTrue(
            "shuffle mode never flipped from $initialShuffle",
            MusicE2eHarness.pollUntil { playback.shuffleMode.value == !initialShuffle },
        )
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.SHUFFLE_DESC)), TIMEOUT)) {
            "Shuffle button missing on second toggle"
        }.click()
        assertTrue(
            "shuffle mode never returned to $initialShuffle",
            MusicE2eHarness.pollUntil { playback.shuffleMode.value == initialShuffle },
        )
        if (playback.shuffleMode.value) {
            requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.SHUFFLE_DESC)), TIMEOUT)).click()
            assertTrue("could not disable shuffle", MusicE2eHarness.pollUntil { !playback.shuffleMode.value })
        }

        // Play/Pause toggle on full player.
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.PAUSE_DESC)), TIMEOUT)) {
            "Pause button missing on full player"
        }.click()
        assertTrue("Pause button never paused playback", MusicE2eHarness.pollUntil { !playback.isPlaying.value })
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.PLAY_DESC)), TIMEOUT)) {
            "Play button never appeared after pausing"
        }.click()
        assertTrue("Play button never resumed playback", MusicE2eHarness.pollUntil { playback.isPlaying.value })

        // Skip Next advances to TRACK_TWO; Skip Previous returns to TRACK_ONE.
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.NEXT_DESC)), TIMEOUT)) {
            "Skip Next button missing on full player"
        }.click()
        assertTrue(
            "Skip Next never advanced to $TRACK_TWO",
            MusicE2eHarness.pollUntil {
                playback.currentMediaItem.value
                    ?.mediaMetadata
                    ?.title
                    ?.toString() == TRACK_TWO
            },
        )
        assertNotNull(
            "$TRACK_TWO title missing on full player after skip next",
            device.wait(Until.findObject(By.text(TRACK_TWO)), TIMEOUT),
        )

        val prevBtn =
            requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.PREVIOUS_DESC)), TIMEOUT)) {
                "Skip Previous button missing on full player"
            }
        prevBtn.click()
        if (!MusicE2eHarness.pollUntil(SKIP_PREV_RETRY_MS) {
                playback.currentMediaItem.value
                    ?.mediaMetadata
                    ?.title
                    ?.toString() == TRACK_ONE
            }
        ) {
            requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.PREVIOUS_DESC)), TIMEOUT)).click()
        }
        assertTrue(
            "Skip Previous never returned to $TRACK_ONE",
            MusicE2eHarness.pollUntil {
                playback.currentMediaItem.value
                    ?.mediaMetadata
                    ?.title
                    ?.toString() == TRACK_ONE
            },
        )

        // Artist and Album links open their respective detail screens and Back returns to full player.
        requireNotNull(device.wait(Until.findObject(By.text(ARTIST_NAME)), TIMEOUT)) {
            "artist link missing in full player"
        }.click()
        assertNotNull(
            "ArtistDetail never opened from full player artist link",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_ARTIST)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.BACK_DESC)), TIMEOUT)).click()
        assertTrue(
            "ArtistDetail did not close after Back",
            device.wait(Until.gone(By.text(MusicE2eHarness.LABEL_ARTIST)), TIMEOUT),
        )
        assertNotNull(
            "full player did not return after ArtistDetail Back",
            device.wait(Until.findObject(By.desc(MusicE2eHarness.SEEK_BAR_DESC)), TIMEOUT),
        )

        requireNotNull(device.wait(Until.findObject(By.text(ALBUM_NAME)), TIMEOUT)) {
            "album link missing in full player"
        }.click()
        assertNotNull(
            "AlbumDetail never opened from full player album link",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_ALBUM)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.BACK_DESC)), TIMEOUT)).click()
        assertTrue(
            "AlbumDetail did not close after Back",
            device.wait(Until.gone(By.text(MusicE2eHarness.LABEL_ALBUM)), TIMEOUT),
        )

        // Source jump returns to the library tabs.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.GO_TO_ALL_SONGS)), TIMEOUT)) {
            "Go to All Songs missing after returning from detail"
        }.click()
        assertNotNull(
            "bottom tabs never returned after tapping Go to All Songs",
            device.wait(Until.findObject(By.text(MusicE2eHarness.ALBUMS_TAB)), TIMEOUT),
        )

        // Now Playing mini bar: switch to Albums tab so track titles only appear on the mini bar.
        requireNotNull(device.wait(Until.findObject(By.text(MusicE2eHarness.ALBUMS_TAB)), TIMEOUT)).click()
        assertNotNull(
            "NowPlayingBar missing current track title on Albums tab",
            device.wait(Until.findObject(By.text(TRACK_ONE)), TIMEOUT),
        )
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.PAUSE_DESC)), TIMEOUT)) {
            "NowPlayingBar Pause button missing"
        }.click()
        assertTrue("NowPlayingBar Pause never paused playback", MusicE2eHarness.pollUntil { !playback.isPlaying.value })
        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.PLAY_DESC)), TIMEOUT)) {
            "NowPlayingBar Play button missing when paused"
        }.click()
        assertTrue("NowPlayingBar Play never resumed playback", MusicE2eHarness.pollUntil { playback.isPlaying.value })

        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.NEXT_DESC)), TIMEOUT)) {
            "NowPlayingBar Next button missing"
        }.click()
        assertTrue(
            "NowPlayingBar Next never skipped to $TRACK_TWO",
            MusicE2eHarness.pollUntil {
                playback.currentMediaItem.value
                    ?.mediaMetadata
                    ?.title
                    ?.toString() == TRACK_TWO
            },
        )
        requireNotNull(device.wait(Until.findObject(By.text(TRACK_TWO)), TIMEOUT)) {
            "NowPlayingBar did not update title to $TRACK_TWO"
        }.click()
        assertNotNull(
            "tapping NowPlayingBar never reopened full player",
            device.wait(Until.findObject(By.desc(MusicE2eHarness.SEEK_BAR_DESC)), TIMEOUT),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun verifyRepeatCycle(playback: PlaybackManager) {
        val startMode = playback.repeatMode.value
        var current = startMode
        repeat(3) {
            val expectedDesc =
                if (current == Player.REPEAT_MODE_ONE) {
                    MusicE2eHarness.REPEAT_ONE_DESC
                } else {
                    MusicE2eHarness.REPEAT_DESC
                }
            val repeatBtn = device.wait(Until.findObject(By.desc(expectedDesc)), TIMEOUT)
            assertNotNull("Repeat button ($expectedDesc) missing for mode $current", repeatBtn)
            repeatBtn!!.click()
            val expectedNext = nextRepeatMode(current)
            assertTrue(
                "repeat mode never transitioned from $current to $expectedNext (now ${playback.repeatMode.value})",
                MusicE2eHarness.pollUntil { playback.repeatMode.value == expectedNext },
            )
            current = expectedNext
        }
        assertEquals("3 repeat taps must return to the starting repeat mode", startMode, current)
    }

    private fun assertQueueOrder(playback: PlaybackManager) {
        var titles = emptyList<String>()
        assertTrue(
            "Media3 player queue never populated with both seeded tracks",
            MusicE2eHarness.pollUntil {
                instrumentation.runOnMainSync {
                    val p = playback.player.value
                    titles =
                        if (p == null) {
                            emptyList()
                        } else {
                            (0 until p.mediaItemCount).mapNotNull { idx ->
                                p
                                    .getMediaItemAt(idx)
                                    .mediaMetadata.title
                                    ?.toString()
                            }
                        }
                }
                val firstIdx = titles.indexOf(TRACK_ONE)
                firstIdx >= 0 && titles.getOrNull(firstIdx + 1) == TRACK_TWO
            },
        )
        val allSongs = runBlocking { MusicRepository.get(targetContext).getAllMusic() }
        val firstSong = allSongs.first { it.title == TRACK_ONE }
        val origin = queueOriginSongs(allSongs, emptyList(), SOURCE_ALL_SONGS, firstSong.id)
        assertTrue(
            "queueOriginSongs must list $TRACK_TWO as upcoming after $TRACK_ONE",
            origin.songs.firstOrNull()?.title == TRACK_TWO,
        )
    }

    private companion object {
        private const val TIMEOUT = MusicE2eHarness.CONTENT_TIMEOUT_MS
        private const val SKIP_PREV_RETRY_MS = 3_000L
        private const val TRACK_ONE = "AAA Player Track 01"
        private const val TRACK_TWO = "AAA Player Track 02"
        private const val ARTIST_NAME = "AAA Player Artist"
        private const val ALBUM_NAME = "AAA Player Album"
    }
}
