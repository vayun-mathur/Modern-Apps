package com.vayunmathur.music.platform

import android.app.Application
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ViewModel playlist actions on device, where the SQLCipher database can
 * actually open (its native library cannot load under Robolectric).
 */
class MusicViewModelDeviceTest {

    private val app: Application
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    private fun viewModel(): MusicViewModel =
        MusicViewModel(app, MusicRepository.get(app), PlaybackManager.getInstance(app))

    @Test
    fun playlistActionsRoundTrip() {
        val repo = MusicRepository.get(app)
        val vm = viewModel()

        val created = CountDownLatch(1)
        var createdId = -1L
        vm.createPlaylist("Device Mix") { id ->
            createdId = id
            created.countDown()
        }
        assertTrue(created.await(15, TimeUnit.SECONDS))
        assertTrue(createdId > 0)

        try {
            runBlocking {
                assertTrue(repo.getAllPlaylists().any { it.id == createdId && it.name == "Device Mix" })
                assertEquals(emptyList<Long>(), vm.getMusicInPlaylist(createdId))
            }

            vm.addMusicToPlaylist(createdId, 4242L)
            val deadline = SystemClock.uptimeMillis() + 15_000L
            var members: List<Long> = emptyList()
            while (SystemClock.uptimeMillis() < deadline) {
                members = runBlocking { repo.getFromRight(createdId, TYPE_MUSIC_PLAYLIST) }
                if (members == listOf(4242L)) break
                SystemClock.sleep(100L)
            }
            assertEquals(listOf(4242L), members)

            vm.removeMusicFromPlaylist(createdId, 4242L)
            vm.renamePlaylist(Playlist(id = createdId, name = "Device Mix"), "Device Mix Renamed")
            val done = CountDownLatch(1)
            vm.deletePlaylist(Playlist(id = createdId, name = "Device Mix Renamed")) { done.countDown() }
            assertTrue(done.await(15, TimeUnit.SECONDS))
            runBlocking {
                assertTrue(repo.getAllPlaylists().none { it.id == createdId })
            }
            createdId = -1L
        } finally {
            if (createdId > 0) {
                runBlocking {
                    repo.deleteFromRight(createdId, TYPE_MUSIC_PLAYLIST)
                    repo.deletePlaylistById(createdId)
                }
            }
        }
    }
}
