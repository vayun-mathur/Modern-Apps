package com.vayunmathur.music.ui

import android.app.UiAutomation
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.platform.PlaybackManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect tests for Music: seeded tracks must actually play (position and
 * playing state advance through [PlaybackManager], the session the UI binds
 * to), pause must stop the advance, skip must change the track, and a playlist
 * must rename and delete through the UI with the repository agreeing.
 *
 * Seeding copies the SeededLibraryDeviceTest MP3 pattern with unique E2EFX
 * titles so the rows never collide with the shipped seed data.
 */
@RunWith(AndroidJUnit4::class)
class MusicPlaybackEffectTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val seededUris = mutableListOf<Uri>()
    private var playlistId: Long = -1

    @After
    fun cleanup() {
        runBlocking {
            val repo = MusicRepository.get(targetContext)
            if (playlistId > 0) repo.deletePlaylistById(playlistId)
            playlistId = -1
        }
        for (uri in seededUris) {
            try {
                targetContext.contentResolver.delete(uri, null, null)
            } catch (ignored: SecurityException) {
                // Row already gone.
            }
        }
        seededUris.clear()
    }

    @Test
    fun seededTracks_playPauseSkip_changePlaybackState() {
        val suffix = System.currentTimeMillis() % 100000
        val first = "E2EFX Tone A $suffix"
        val second = "E2EFX Tone B $suffix"
        seedSong(first)
        seedSong(second)
        awaitLibrarySongs(first, second)
        launch()

        val playback = PlaybackManager.getInstance(targetContext)
        val firstRow = device.wait(Until.findObject(By.text(first)), CONTENT_TIMEOUT_MS)
        assertNotNull("first seeded track never appeared in the Songs list", firstRow)
        firstRow!!.click()

        // Play effect: the player opens, reports playing, and position moves.
        assertNotNull(
            "now-playing never offered Pause after tapping a track",
            device.wait(Until.findObject(By.desc(PAUSE_DESC)), CONTENT_TIMEOUT_MS),
        )
        assertTrue("playback never reported playing", awaitTrue { playback.isPlaying.value })
        val positionBefore = playback.currentPosition.value
        Thread.sleep(ADVANCE_WAIT_MS)
        assertTrue(
            "playback position did not advance (was $positionBefore, now ${playback.currentPosition.value})",
            playback.currentPosition.value > positionBefore,
        )
        assertEquals(first, playback.currentMediaItem.value?.mediaMetadata?.title?.toString())

        // Pause effect: playing flips off and position stops advancing.
        val pause = device.wait(Until.findObject(By.desc(PAUSE_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("Pause control missing from the player", pause)
        pause!!.click()
        assertTrue("pause never reported", awaitTrue { !playback.isPlaying.value })
        val pausedPosition = playback.currentPosition.value
        Thread.sleep(ADVANCE_WAIT_MS)
        assertEquals(
            "position kept advancing while paused",
            pausedPosition,
            playback.currentPosition.value,
        )

        // Resume, then skip: the current track title must change.
        val play = device.wait(Until.findObject(By.desc(PLAY_DESC)), CONTENT_TIMEOUT_MS)
        if (play != null) {
            play.click()
            assertTrue("resume never reported playing", awaitTrue { playback.isPlaying.value })
        }
        val next = device.wait(Until.findObject(By.desc(NEXT_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("skip-next control missing from the player", next)
        next!!.click()
        assertTrue(
            "skip never changed the current track",
            awaitTrue {
                playback.currentMediaItem.value?.mediaMetadata?.title?.toString() == second
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun playlist_renameAndDeleteThroughUi_updatesRepository() {
        val suffix = System.currentTimeMillis() % 100000
        val before = "E2EFX List $suffix"
        val after = "E2EFX Renamed $suffix"
        runBlocking {
            playlistId = MusicRepository.get(targetContext).upsertPlaylist(Playlist(name = before))
        }
        assertTrue("playlist seed failed", playlistId > 0)
        launch()

        val playlistsTab = device.wait(Until.findObject(By.text(PLAYLISTS_TAB)), CONTENT_TIMEOUT_MS)
        assertNotNull("Playlists tab never appeared", playlistsTab)
        playlistsTab!!.click()
        val row = device.wait(Until.findObject(By.text(before)), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded playlist never appeared in the list", row)
        row!!.click()

        // Rename: tapping the detail title opens the rename dialog.
        val title = device.wait(Until.findObject(By.text(before)), CONTENT_TIMEOUT_MS)
        assertNotNull("playlist detail title never appeared", title)
        title!!.click()
        assertNotNull(
            "rename dialog never opened",
            device.wait(Until.findObject(By.text(RENAME_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val field = device.wait(Until.findObject(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("rename field never appeared", field)
        field!!.text = after
        val rename = device.wait(Until.findObject(By.text(RENAME_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("rename confirm button missing", rename)
        rename!!.click()
        assertNotNull(
            "renamed playlist never showed in the detail",
            device.wait(Until.findObject(By.text(after)), CONTENT_TIMEOUT_MS),
        )
        runBlocking {
            assertTrue(
                "repository did not persist the rename",
                MusicRepository.get(targetContext).getAllPlaylists()
                    .any { it.id == playlistId && it.name == after },
            )
        }

        // Delete: the detail delete affordance asks, then the row is gone.
        val delete = device.wait(Until.findObject(By.desc(DELETE_PLAYLIST_DESC)), CONTENT_TIMEOUT_MS)
        assertNotNull("delete playlist affordance missing from the detail", delete)
        delete!!.click()
        assertNotNull(
            "delete confirmation never appeared",
            device.wait(Until.findObject(By.text(DELETE_DIALOG_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val confirm = device.wait(Until.findObject(By.text(DELETE_BUTTON)), CONTENT_TIMEOUT_MS)
        assertNotNull("delete confirm button missing", confirm)
        confirm!!.click()
        runBlocking {
            assertFalse(
                "repository still holds the deleted playlist",
                MusicRepository.get(targetContext).getAllPlaylists().any { it.id == playlistId },
            )
        }
        playlistId = -1
        assertEquals(packageName, device.currentPackageName)
    }

    private fun seedSong(title: String) {
        val resolver = targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "$title.mp3")
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, "E2EFX Artist")
            put(MediaStore.Audio.Media.ALBUM, "E2EFX Album")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/E2eFx")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("MediaStore audio insert must succeed", uri)
        seededUris += uri!!
        resolver.openOutputStream(uri)!!.use { it.write(mp3Bytes(title)) }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
            null,
            null,
        )
    }

    private fun awaitLibrarySongs(vararg titles: String) {
        val repo = MusicRepository.get(targetContext)
        val deadline = System.currentTimeMillis() + LIBRARY_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val found = runBlocking {
                repo.refresh()
                repo.getAllMusic().map { it.title }
            }
            if (titles.all { it in found }) return
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("seeded tracks never appeared in the music library: ${titles.toList()}")
    }

    /** Long silent MP3 with ID3 title/artist/album, so playback can advance and skip. */
    private fun mp3Bytes(title: String): ByteArray {
        val out = ByteArrayOutputStream()
        val tagOut = ByteArrayOutputStream()
        fun collect(id: String, text: String) {
            val payload = byteArrayOf(3) + text.toByteArray(Charsets.UTF_8)
            tagOut.write(id.toByteArray(Charsets.US_ASCII))
            repeat(4) { tagOut.write(payload.size ushr (24 - 8 * it)) }
            tagOut.write(0)
            tagOut.write(0)
            tagOut.write(payload)
        }
        collect("TIT2", title)
        collect("TPE1", "E2EFX Artist")
        collect("TALB", "E2EFX Album")
        val tag = tagOut.toByteArray()
        out.write("ID3".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(0)
        out.write(0)
        repeat(4) { out.write((tag.size ushr (21 - 7 * it)) and 0x7F) }
        out.write(tag)
        val frame = ByteArray(417)
        frame[0] = 0xFF.toByte()
        frame[1] = 0xFB.toByte()
        frame[2] = 0x90.toByte()
        repeat(FRAME_COUNT) { out.write(frame) }
        return out.toByteArray()
    }

    private fun awaitTrue(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun launch() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "library tabs never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(ALBUMS_TAB_LABEL)), CONTENT_TIMEOUT_MS),
        )
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val LIBRARY_TIMEOUT_MS = 60_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private const val ADVANCE_WAIT_MS = 2_500L
        private const val FRAME_COUNT = 2_000
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val ALBUMS_TAB_LABEL = "Albums"
        private const val PLAYLISTS_TAB = "Playlists"
        private const val PAUSE_DESC = "Pause"
        private const val PLAY_DESC = "Play"
        private const val NEXT_DESC = "Next"
        private const val RENAME_DIALOG_TITLE = "Rename Playlist"
        private const val DELETE_DIALOG_TITLE = "Delete Playlist"
        private const val DELETE_PLAYLIST_DESC = "Delete Playlist"
        private const val RENAME_BUTTON = "Rename"
        private const val DELETE_BUTTON = "Delete"
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
