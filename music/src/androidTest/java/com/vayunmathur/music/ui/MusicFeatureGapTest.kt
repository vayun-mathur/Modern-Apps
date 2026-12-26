package com.vayunmathur.music.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.platform.PlaybackManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Music: search over a seeded library, live playback
 * queue progression, and the shuffle toggle.
 *
 * Honest scope notes for phone (`Medium_Phone` portrait):
 * - The phone app has no settings page, no equalizer, and no sleep timer (see
 *   `Route.kt` and `WearRoute` — "the phone has no settings page"); the
 *   phone-side playback toggles are shuffle and repeat, asserted against
 *   [PlaybackManager].
 * - `NowPlayingScreen`'s side-by-side `Queue` / `Lyrics` segmented pane is
 *   rendered only on Expanded widths (`isExpandedWidth()`). On compact phones
 *   the queue is exercised through the active Media3 timeline,
 *   [queueOriginSongs], and Next/Previous transport controls.
 */
@RunWith(AndroidJUnit4::class)
class MusicFeatureGapTest {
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
    fun cleanup() {
        MusicE2eHarness.pausePlaybackIfPlaying(instrumentation)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
    }

    @Test
    fun searchJourney_seededLibrary_findsTrack() {
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = SEARCH_TRACK,
                artist = "AAA Gap Artist",
                album = "AAA Gap Album",
                trackNumber = 1,
                subdir = "Gap",
            )
        MusicE2eHarness.awaitLibraryTracks(targetContext, SEARCH_TRACK)
        MusicE2eHarness.launchGranted(instrumentation, device)

        val field = device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)
        assertNotNull("search field never appeared", field)
        field!!.text = SEARCH_TRACK
        assertNotNull(
            "seeded track never appeared in search results",
            device.wait(Until.findObject(By.text(SEARCH_TRACK)), TIMEOUT),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun queue_playFirstTrack_queuesAndAdvancesToNextTrack() {
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = QUEUE_A,
                artist = "AAA Gap Artist",
                album = "AAA Gap Album",
                trackNumber = 1,
                subdir = "Gap",
            )
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = QUEUE_B,
                artist = "AAA Gap Artist",
                album = "AAA Gap Album",
                trackNumber = 2,
                subdir = "Gap",
            )
        MusicE2eHarness.awaitLibraryTracks(targetContext, QUEUE_A, QUEUE_B)
        MusicE2eHarness.launchGranted(instrumentation, device)

        val playback = PlaybackManager.getInstance(targetContext)
        val row = device.wait(Until.findObject(By.text(QUEUE_A)), TIMEOUT)
        assertNotNull("first seeded track never appeared", row)
        row!!.click()
        assertNotNull(
            "now-playing never offered Pause after tapping a track",
            device.wait(Until.findObject(By.desc(MusicE2eHarness.PAUSE_DESC)), TIMEOUT),
        )
        assertTrue("playback never reported playing", MusicE2eHarness.pollUntil { playback.isPlaying.value })

        val allSongs = runBlocking { MusicRepository.get(targetContext).getAllMusic() }
        val firstSong = allSongs.first { it.title == QUEUE_A }
        val upcoming = queueOriginSongs(allSongs, emptyList(), SOURCE_ALL_SONGS, firstSong.id).songs
        assertEquals("upcoming queue must start with $QUEUE_B", QUEUE_B, upcoming.firstOrNull()?.title)

        requireNotNull(device.wait(Until.findObject(By.desc(MusicE2eHarness.NEXT_DESC)), TIMEOUT)) {
            "skip-next button missing in player"
        }.click()
        assertTrue(
            "next queued track never became current",
            MusicE2eHarness.pollUntil {
                playback.currentMediaItem.value
                    ?.mediaMetadata
                    ?.title
                    ?.toString() == QUEUE_B
            },
        )
        assertNotNull(
            "next track title never appeared in the player",
            device.wait(Until.findObject(By.text(QUEUE_B)), TIMEOUT),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun shuffleToggle_stateFlips() {
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = SHUFFLE_TRACK,
                artist = "AAA Gap Artist",
                album = "AAA Gap Album",
                trackNumber = 1,
                subdir = "Gap",
            )
        MusicE2eHarness.awaitLibraryTracks(targetContext, SHUFFLE_TRACK)
        MusicE2eHarness.launchGranted(instrumentation, device)

        val row = device.wait(Until.findObject(By.text(SHUFFLE_TRACK)), TIMEOUT)
        assertNotNull("seeded track never appeared for shuffle", row)
        row!!.click()
        val playback = PlaybackManager.getInstance(targetContext)
        val before = playback.shuffleMode.value
        val toggle = device.wait(Until.findObject(By.desc(MusicE2eHarness.SHUFFLE_DESC)), TIMEOUT)
        assertNotNull("shuffle control never appeared in the player", toggle)
        toggle!!.click()
        assertTrue(
            "shuffle state never flipped (was $before)",
            MusicE2eHarness.pollUntil { playback.shuffleMode.value != before },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val TIMEOUT = MusicE2eHarness.CONTENT_TIMEOUT_MS
        private const val SEARCH_TRACK = "AAA Gap Tune 01"
        private const val QUEUE_A = "AAA Gap Queue 01"
        private const val QUEUE_B = "AAA Gap Queue 02"
        private const val SHUFFLE_TRACK = "AAA Gap Shuffle 01"
    }
}
