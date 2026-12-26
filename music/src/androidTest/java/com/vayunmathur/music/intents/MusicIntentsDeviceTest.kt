package com.vayunmathur.music.intents

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.data.Playlist
import com.vayunmathur.music.data.TYPE_MUSIC_PLAYLIST
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Assistant intent activities on device: they finish synchronously, do
 * their work in the background, and answer over a ResultReceiver.
 */
class MusicIntentsDeviceTest {
    private class CapturingReceiver : ResultReceiver(Handler(Looper.getMainLooper())) {
        val latch = CountDownLatch(1)

        @Volatile var code: Int? = null

        @Volatile var data: Bundle? = null

        override fun onReceiveResult(
            resultCode: Int,
            resultData: Bundle?,
        ) {
            code = resultCode
            data = resultData
            latch.countDown()
        }
    }

    private fun launchAndCapture(
        activity: Class<*>,
        dataJson: String?,
    ): CapturingReceiver {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val receiver = CapturingReceiver()
        val intent =
            Intent(context, activity).apply {
                if (dataJson != null) putExtra("DATA", dataJson)
                putExtra("RECEIVER", receiver)
            }
        ActivityScenario.launch<Activity>(intent).use {
            assertTrue(
                "intent activity must answer within 30s",
                receiver.latch.await(30, TimeUnit.SECONDS),
            )
        }
        return receiver
    }

    @Test
    fun searchAnswersOkWithResult() {
        val receiver = launchAndCapture(SearchIntent::class.java, "\"anything\"")
        assertEquals(Activity.RESULT_OK, receiver.code)
    }

    @Test
    fun searchWithMalformedInputIsCanceled() {
        val receiver = launchAndCapture(SearchIntent::class.java, "not json")
        assertEquals(Activity.RESULT_CANCELED, receiver.code)
    }

    @Test
    fun searchWithoutInputIsCanceled() {
        val receiver = launchAndCapture(SearchIntent::class.java, null)
        assertEquals(Activity.RESULT_CANCELED, receiver.code)
    }

    @Test
    fun playUnknownSongIsAnOkNoOp() {
        val receiver =
            launchAndCapture(
                PlayIntent::class.java,
                "{\"id\": 999999, \"type\": \"song\"}",
            )
        assertEquals(Activity.RESULT_OK, receiver.code)
    }

    @Test
    fun playFromUnknownPlaylistIsAnOkNoOp() {
        val receiver =
            launchAndCapture(
                PlayIntent::class.java,
                "{\"id\": 999999, \"type\": \"playlist\"}",
            )
        assertEquals(Activity.RESULT_OK, receiver.code)
    }

    @Test
    fun playWithUnknownTypeIsAnOkNoOp() {
        val receiver =
            launchAndCapture(
                PlayIntent::class.java,
                "{\"id\": 1, \"type\": \"genre\"}",
            )
        assertEquals(Activity.RESULT_OK, receiver.code)
    }

    @Test
    fun nowPlayingIntentAnswersOk() {
        val receiver = launchAndCapture(NowPlayingIntent::class.java, "{}")
        assertEquals(Activity.RESULT_OK, receiver.code)
    }

    @Test
    fun getPlaylistsAndTracksIntentsRoundTripSeededPlaylist() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = MusicRepository.get(context)
        val playlistId = runBlocking { repo.upsertPlaylist(Playlist(name = "Intent Seeded Mix")) }
        try {
            val playlistsReceiver =
                launchAndCapture(
                    GetPlaylistsIntent::class.java,
                    "{\"query\": \"Intent Seeded Mix\", \"limit\": 10}",
                )
            assertEquals(Activity.RESULT_OK, playlistsReceiver.code)
            val playlistsJson = playlistsReceiver.data?.getString("RESPONSE_DATA").orEmpty()
            assertTrue(
                "expected seeded playlist in result: $playlistsJson",
                playlistsJson.contains("Intent Seeded Mix"),
            )

            val tracksReceiver =
                launchAndCapture(
                    GetPlaylistTracksIntent::class.java,
                    "{\"playlistId\": $playlistId, \"query\": \"\", \"limit\": 10}",
                )
            assertEquals(Activity.RESULT_OK, tracksReceiver.code)
            val tracksJson = tracksReceiver.data?.getString("RESPONSE_DATA").orEmpty()
            assertTrue(
                "expected playlist name in tracks result: $tracksJson",
                tracksJson.contains("Intent Seeded Mix"),
            )
        } finally {
            runBlocking {
                repo.deleteFromRight(playlistId, TYPE_MUSIC_PLAYLIST)
                repo.deletePlaylistById(playlistId)
            }
        }
    }
}
