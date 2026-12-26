package com.vayunmathur.music.ui

import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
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
 * Effect tests for Music: seeded tracks must actually play (position and
 * playing state advance through [PlaybackManager], the session the UI binds
 * to), pause must stop the advance, resume must continue advancing, skip must
 * change the track, and a playlist must rename and delete through the UI with
 * the repository agreeing.
 */
@RunWith(AndroidJUnit4::class)
class MusicPlaybackEffectTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val seededUris = mutableListOf<Uri>()
    private var playlistId: Long = -1

    @Before
    fun setup() {
        MusicE2eHarness.grantAllRequestedPermissions(instrumentation)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
        MusicE2eHarness.deletePlaylistsByName(targetContext, PLAYLIST_BEFORE, PLAYLIST_AFTER)
    }

    @After
    fun cleanup() {
        MusicE2eHarness.pausePlaybackIfPlaying(instrumentation)
        runBlocking {
            val repo = MusicRepository.get(targetContext)
            if (playlistId > 0) repo.deletePlaylistById(playlistId)
            playlistId = -1
        }
        MusicE2eHarness.deletePlaylistsByName(targetContext, PLAYLIST_BEFORE, PLAYLIST_AFTER)
        MusicE2eHarness.cleanupTracks(targetContext, seededUris)
    }

    @Test
    fun seededTracks_playPauseSkip_changePlaybackState() {
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TONE_A,
                artist = "AAA Effect Artist",
                album = "AAA Effect Album",
                trackNumber = 1,
                subdir = "Effect",
            )
        seededUris +=
            MusicE2eHarness.seedTrack(
                context = targetContext,
                title = TONE_B,
                artist = "AAA Effect Artist",
                album = "AAA Effect Album",
                trackNumber = 2,
                subdir = "Effect",
            )
        MusicE2eHarness.awaitLibraryTracks(targetContext, TONE_A, TONE_B)
        MusicE2eHarness.launchGranted(instrumentation, device)

        val playback = PlaybackManager.getInstance(targetContext)
        val firstRow = device.wait(Until.findObject(By.text(TONE_A)), TIMEOUT)
        assertNotNull("first seeded track never appeared in the Home tab", firstRow)
        firstRow!!.click()

        // Play effect: player opens, reports playing, and position advances.
        assertNotNull(
            "now-playing never offered Pause after tapping a track",
            device.wait(Until.findObject(By.desc(MusicE2eHarness.PAUSE_DESC)), TIMEOUT),
        )
        assertTrue("playback never reported playing", MusicE2eHarness.pollUntil { playback.isPlaying.value })
        val positionBefore = playback.currentPosition.value
        assertTrue(
            "playback position did not advance (was $positionBefore, now ${playback.currentPosition.value})",
            MusicE2eHarness.pollUntil(ADVANCE_TIMEOUT_MS) { playback.currentPosition.value > positionBefore },
        )
        assertEquals(
            TONE_A,
            playback.currentMediaItem.value
                ?.mediaMetadata
                ?.title
                ?.toString(),
        )

        // Pause effect: playing flips off and position stops advancing.
        val pause = device.wait(Until.findObject(By.desc(MusicE2eHarness.PAUSE_DESC)), TIMEOUT)
        assertNotNull("Pause control missing from the player", pause)
        pause!!.click()
        assertTrue("pause never reported", MusicE2eHarness.pollUntil { !playback.isPlaying.value })
        val pausedPosition = playback.currentPosition.value
        SystemClock.sleep(PAUSED_HOLD_MS)
        assertEquals(
            "position kept advancing while paused",
            pausedPosition,
            playback.currentPosition.value,
        )

        // Resume, then skip: current track title changes to TONE_B.
        val play = device.wait(Until.findObject(By.desc(MusicE2eHarness.PLAY_DESC)), TIMEOUT)
        assertNotNull("Play control missing while paused", play)
        play!!.click()
        assertTrue("resume never reported playing", MusicE2eHarness.pollUntil { playback.isPlaying.value })

        val next = device.wait(Until.findObject(By.desc(MusicE2eHarness.NEXT_DESC)), TIMEOUT)
        assertNotNull("skip-next control missing from the player", next)
        next!!.click()
        assertTrue(
            "skip never changed the current track",
            MusicE2eHarness.pollUntil {
                playback.currentMediaItem.value
                    ?.mediaMetadata
                    ?.title
                    ?.toString() == TONE_B
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun playlist_renameAndDeleteThroughUi_updatesRepository() {
        runBlocking {
            playlistId = MusicRepository.get(targetContext).upsertPlaylist(Playlist(name = PLAYLIST_BEFORE))
        }
        assertTrue("playlist seed failed", playlistId > 0)
        MusicE2eHarness.launchGranted(instrumentation, device)

        val playlistsTab = device.wait(Until.findObject(By.text(MusicE2eHarness.PLAYLISTS_TAB)), TIMEOUT)
        assertNotNull("Playlists tab never appeared", playlistsTab)
        playlistsTab!!.click()
        val row = device.wait(Until.findObject(By.text(PLAYLIST_BEFORE)), TIMEOUT)
        assertNotNull("seeded playlist never appeared in the list", row)
        row!!.click()
        assertNotNull(
            "playlist detail never opened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.LABEL_PLAYLIST)), TIMEOUT),
        )

        // Rename: tapping the detail title opens the rename dialog.
        val title = device.wait(Until.findObject(By.text(PLAYLIST_BEFORE)), TIMEOUT)
        assertNotNull("playlist detail title never appeared", title)
        title!!.click()
        assertNotNull(
            "rename dialog never opened",
            device.wait(Until.findObject(By.text(MusicE2eHarness.RENAME_DIALOG_TITLE)), TIMEOUT),
        )
        val field = device.wait(Until.findObject(By.clazz(MusicE2eHarness.EDIT_TEXT_CLASS)), TIMEOUT)
        assertNotNull("rename field never appeared", field)
        field!!.text = PLAYLIST_AFTER
        val rename = device.wait(Until.findObject(By.text(MusicE2eHarness.RENAME_BUTTON)), TIMEOUT)
        assertNotNull("rename confirm button missing", rename)
        rename!!.click()
        assertNotNull(
            "renamed playlist never showed in the detail",
            device.wait(Until.findObject(By.text(PLAYLIST_AFTER)), TIMEOUT),
        )
        assertTrue(
            "repository did not persist the rename",
            MusicE2eHarness.pollUntil {
                runBlocking {
                    MusicRepository
                        .get(targetContext)
                        .getAllPlaylists()
                        .any { it.id == playlistId && it.name == PLAYLIST_AFTER }
                }
            },
        )

        // Delete: the detail delete affordance asks, then the row is gone.
        val delete = device.wait(Until.findObject(By.descContains(MusicE2eHarness.DELETE_PLAYLIST_DESC)), TIMEOUT)
        assertNotNull("delete playlist affordance missing from the detail", delete)
        delete!!.click()
        assertNotNull(
            "delete confirmation never appeared",
            device.wait(Until.findObject(By.text(MusicE2eHarness.DELETE_DIALOG_TITLE)), TIMEOUT),
        )
        val confirm = device.wait(Until.findObject(By.text(MusicE2eHarness.DELETE_BUTTON)), TIMEOUT)
        assertNotNull("delete confirm button missing", confirm)
        confirm!!.click()
        assertTrue(
            "repository still holds the deleted playlist",
            MusicE2eHarness.pollUntil {
                runBlocking {
                    MusicRepository.get(targetContext).getAllPlaylists().none { it.id == playlistId }
                }
            },
        )
        playlistId = -1
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        private const val TIMEOUT = MusicE2eHarness.CONTENT_TIMEOUT_MS
        private const val ADVANCE_TIMEOUT_MS = 10_000L
        private const val PAUSED_HOLD_MS = 1_500L
        private const val TONE_A = "AAA Effect Tone 01"
        private const val TONE_B = "AAA Effect Tone 02"
        private const val PLAYLIST_BEFORE = "AAA Effect List Before"
        private const val PLAYLIST_AFTER = "AAA Effect List After"
    }
}
