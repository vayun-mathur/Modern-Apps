package com.vayunmathur.music.ui

import android.Manifest
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import com.vayunmathur.music.platform.PlaybackManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Shared deterministic harness for `:music` instrumented UI E2E tests.
 *
 * Uses UiDevice polling (Compose Espresso idle-sync reflects on removed hidden
 * InputManager APIs on current Android releases) and [SystemClock.uptimeMillis]
 * for all wait deadlines.
 */
internal object MusicE2eHarness {
    const val CONTENT_TIMEOUT_MS = 20_000L
    const val LIBRARY_TIMEOUT_MS = 60_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val POLL_MS = 250L
    const val DEFAULT_FRAME_COUNT = 2_000

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val PERMISSION_GRANT_BUTTON = "Grant"

    const val HOME_TAB = "Home"
    const val ALBUMS_TAB = "Albums"
    const val ARTISTS_TAB = "Artists"
    const val PLAYLISTS_TAB = "Playlists"

    const val EMPTY_SONGS_TITLE = "No songs yet"
    const val EMPTY_SONGS_MESSAGE = "Music on this device will appear here."
    const val EMPTY_ALBUMS_TITLE = "No albums yet"
    const val EMPTY_ALBUMS_MESSAGE = "Albums on this device will appear here."
    const val EMPTY_ARTISTS_TITLE = "No artists yet"
    const val EMPTY_ARTISTS_MESSAGE = "Artists on this device will appear here."
    const val EMPTY_PLAYLISTS_TITLE = "No playlists yet"
    const val EMPTY_PLAYLISTS_MESSAGE = "Playlists you create will appear here."

    const val LABEL_ALBUM = "Album"
    const val LABEL_ARTIST = "Artist"
    const val LABEL_PLAYLIST = "Playlist"
    const val LABEL_SONGS = "Songs"
    const val LABEL_PLAY = "Play"
    const val LABEL_SHUFFLE = "Shuffle"

    const val PAUSE_DESC = "Pause"
    const val PLAY_DESC = "Play"
    const val NEXT_DESC = "Next"
    const val PREVIOUS_DESC = "Previous"
    const val BACK_DESC = "Back"
    const val CLOSE_DESC = "Close"
    const val ADD_DESC = "Add"
    const val SHUFFLE_DESC = "Shuffle"
    const val REPEAT_DESC = "Repeat"
    const val REPEAT_ONE_DESC = "Repeat one"
    const val NEW_PLAYLIST_DESC = "New Playlist"
    const val ADD_TO_PLAYLIST_DESC = "Add to Playlist"
    const val DELETE_PLAYLIST_DESC = "Delete Playlist"
    const val REMOVE_FROM_PLAYLIST_DESC = "Remove from playlist"
    const val SHUFFLE_ALL_DESC = "Shuffle all songs"
    const val ALBUM_ART_DESC = "Album Art"
    const val SEEK_BAR_DESC = "Playback position"

    const val GO_TO_ALL_SONGS = "Go to All Songs"
    const val NO_LYRICS_AVAILABLE = "No lyrics available"
    const val CREATE_DIALOG_TITLE = "Create Playlist"
    const val RENAME_DIALOG_TITLE = "Rename Playlist"
    const val DELETE_DIALOG_TITLE = "Delete Playlist"
    const val ADD_TO_PLAYLIST_TITLE = "Add to Playlist"
    const val CREATE_BUTTON = "Create"
    const val RENAME_BUTTON = "Rename"
    const val DELETE_BUTTON = "Delete"
    const val CANCEL_BUTTON = "Cancel"
    const val OK_BUTTON = "OK"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    private const val FIXTURE_RELATIVE_ROOT = "Music/E2eMusic"

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun permissionGateRowLabels(): Pair<String, String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            "Audio files" to "Music on this device"
        } else {
            "Files" to "Files on this device"
        }

    fun hasAudioPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, audioPermission()) == PackageManager.PERMISSION_GRANTED

    fun grantAllRequestedPermissions(instrumentation: Instrumentation) {
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        val info =
            try {
                targetContext.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        val uiAutomation = instrumentation.uiAutomation
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
                // Not headlessly grantable.
            } catch (_: IOException) {
                // Shell pipe failed; downstream gate assertions surface it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this API level.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    fun launchRaw(instrumentation: Instrumentation) {
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
    }

    fun launchGranted(
        instrumentation: Instrumentation,
        device: UiDevice,
    ) {
        grantAllRequestedPermissions(instrumentation)
        launchRaw(instrumentation)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "library tabs never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(ALBUMS_TAB)), CONTENT_TIMEOUT_MS),
        )
    }

    fun seedTrack(
        context: Context,
        title: String,
        artist: String = "AAA E2E Artist",
        album: String = "AAA E2E Album",
        trackNumber: Int = 1,
        year: Int = 2024,
        subdir: String = "Default",
        frameCount: Int = DEFAULT_FRAME_COUNT,
    ): Uri {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "$title.mp3")
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.ARTIST, artist)
                put(MediaStore.Audio.Media.ALBUM, album)
                put(MediaStore.Audio.Media.TRACK, trackNumber)
                put(MediaStore.Audio.Media.YEAR, year)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "$FIXTURE_RELATIVE_ROOT/$subdir")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("MediaStore audio insert must succeed for $title", uri)
        resolver.openOutputStream(uri!!)!!.use { stream ->
            stream.write(mp3Bytes(title, artist, album, trackNumber, year, frameCount))
        }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
            null,
            null,
        )
        return uri
    }

    /**
     * Silent 128 kbps MP3 carrying ID3v2.3 UTF-8 metadata frames so MediaStore
     * indexes deterministic title/artist/album/track/year and ExoPlayer can
     * play, seek, pause, and skip cleanly without ending immediately.
     */
    fun mp3Bytes(
        title: String,
        artist: String = "AAA E2E Artist",
        album: String = "AAA E2E Album",
        trackNumber: Int = 1,
        year: Int = 2024,
        frameCount: Int = DEFAULT_FRAME_COUNT,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val tagOut = ByteArrayOutputStream()

        fun collect(
            id: String,
            text: String,
        ) {
            val payload = byteArrayOf(3) + text.toByteArray(Charsets.UTF_8)
            tagOut.write(id.toByteArray(Charsets.US_ASCII))
            repeat(4) { tagOut.write(payload.size ushr (24 - 8 * it)) }
            tagOut.write(0)
            tagOut.write(0)
            tagOut.write(payload)
        }
        collect("TIT2", title)
        collect("TPE1", artist)
        collect("TALB", album)
        collect("TRCK", trackNumber.toString())
        collect("TYER", year.toString())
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
        repeat(frameCount) { out.write(frame) }
        return out.toByteArray()
    }

    fun awaitLibraryTracks(
        context: Context,
        vararg titles: String,
    ) {
        val repo = MusicRepository.get(context)
        val found =
            pollUntil(LIBRARY_TIMEOUT_MS) {
                val songs =
                    runBlocking {
                        repo.refresh()
                        repo.getAllMusic()
                    }
                titles.all { title -> songs.any { it.title == title } }
            }
        assertTrue(
            "seeded tracks never appeared in the music library: ${titles.toList()}",
            found,
        )
    }

    fun cleanupTracks(
        context: Context,
        uris: MutableList<Uri>,
    ) {
        for (uri in uris) {
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
        uris.clear()
        runCatching {
            context.contentResolver.delete(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("$FIXTURE_RELATIVE_ROOT%"),
            )
        }
        runBlocking { MusicRepository.get(context).refresh() }
    }

    fun clearAllPlaylists(context: Context) {
        runBlocking {
            val repo = MusicRepository.get(context)
            repo.deleteByType(TYPE_MUSIC_PLAYLIST)
            for (playlist in repo.getAllPlaylists()) {
                repo.deletePlaylistById(playlist.id)
            }
        }
    }

    fun deletePlaylistsByName(
        context: Context,
        vararg names: String,
    ) {
        val target = names.toSet()
        runBlocking {
            val repo = MusicRepository.get(context)
            for (playlist in repo.getAllPlaylists()) {
                if (playlist.name in target) {
                    repo.deleteFromRight(playlist.id, TYPE_MUSIC_PLAYLIST)
                    repo.deletePlaylistById(playlist.id)
                }
            }
        }
    }

    fun pausePlaybackIfPlaying(instrumentation: Instrumentation) {
        val playback = PlaybackManager.getInstance(instrumentation.targetContext)
        if (playback.isPlaying.value) {
            instrumentation.runOnMainSync { playback.togglePlayPause() }
            pollUntil(GATE_TIMEOUT_MS) { !playback.isPlaying.value }
        }
    }

    fun pollUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        return condition()
    }
}
