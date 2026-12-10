package com.vayunmathur.music.platform

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.vayunmathur.music.data.Music
import com.vayunmathur.music.intents.dispatchAssistantPlay
import com.vayunmathur.music.intents.togglePreviewPlayback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Focused regression tests for playback, intent threading, embedded lyrics
 * container edge cases, and formatting bug fixes.
 */
@RunWith(RobolectricTestRunner::class)
class MusicBugFixRegressionTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun song(id: Long) = Music(
        id = id,
        title = "Song $id",
        artist = "Artist",
        artistId = 1L,
        album = "Album",
        albumId = 10L,
        uri = "content://media/$id",
        duration = 180_000L,
        trackNumber = id.toInt(),
        year = 2024,
        discNumber = 1,
    )

    private class RecordingPlayer(
        private var stateCode: Int,
        private var playing: Boolean,
        private val itemCount: Int = 1,
        looper: Looper = Looper.getMainLooper(),
    ) : SimpleBasePlayer(looper) {
        var playCalls = 0
        var pauseCalls = 0
        var prepareCalls = 0
        var seekCalls = mutableListOf<Pair<Int, Long>>()

        override fun getState(): State {
            val builder = State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                .setPlayWhenReady(playing, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackState(stateCode)
            if (itemCount > 0) {
                val items = (0 until itemCount).map { idx ->
                    MediaItemData.Builder(idx)
                        .setMediaItem(MediaItem.Builder().setMediaId((idx + 1).toString()).build())
                        .setDurationUs(180_000_000L)
                        .build()
                }
                builder.setPlaylist(items)
                builder.setCurrentMediaItemIndex(0)
            }
            return builder.build()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            playing = playWhenReady
            if (playWhenReady) playCalls++ else pauseCalls++
            return Futures.immediateVoidFuture()
        }

        override fun handlePrepare(): ListenableFuture<*> {
            prepareCalls++
            if (stateCode == STATE_IDLE) stateCode = STATE_READY
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            seekCalls.add(mediaItemIndex to positionMs)
            if (stateCode == STATE_ENDED) stateCode = STATE_READY
            return Futures.immediateVoidFuture()
        }
    }

    @Test
    fun dispatchAssistantPlayWaitsForControllerAndRunsOnMainThread() = runBlocking(Dispatchers.IO) {
        val fakeMain = HandlerThread("play-intent-main").apply { start() }
        val mainDispatcher = Handler(fakeMain.looper).asCoroutineDispatcher("play-intent-main")
        try {
            val playerFlow = MutableStateFlow<Player?>(null)
            var calledOn: Thread? = null
            var playedIds: List<Long> = emptyList()

            val job = async(Dispatchers.IO) {
                dispatchAssistantPlay(
                    songsToPlay = listOf(song(1L), song(2L)),
                    playerFlow = playerFlow,
                    playSong = { songs ->
                        calledOn = Thread.currentThread()
                        playedIds = songs.map { it.id }
                    },
                    mainDispatcher = mainDispatcher,
                    connectWaitMs = 2_000L,
                )
            }
            delay(40L)
            playerFlow.value = RecordingPlayer(Player.STATE_IDLE, playing = false, looper = fakeMain.looper)

            assertTrue(job.await())
            assertEquals(fakeMain.looper.thread, calledOn)
            assertEquals(listOf(1L, 2L), playedIds)
        } finally {
            fakeMain.quitSafely()
        }
    }

    @Test
    fun dispatchAssistantPlayReturnsFalseOnTimeoutOrEmptyQueue() = runBlocking(Dispatchers.IO) {
        val neverConnects = MutableStateFlow<Player?>(null)
        var called = false
        assertFalse(
            dispatchAssistantPlay(
                songsToPlay = listOf(song(1L)),
                playerFlow = neverConnects,
                playSong = { called = true },
                mainDispatcher = Dispatchers.Unconfined,
                connectWaitMs = 50L,
            ),
        )
        assertFalse(called)
        assertFalse(
            dispatchAssistantPlay(
                songsToPlay = emptyList(),
                playerFlow = MutableStateFlow(RecordingPlayer(Player.STATE_READY, false)),
                playSong = { called = true },
                mainDispatcher = Dispatchers.Unconfined,
                connectWaitMs = 50L,
            ),
        )
        assertFalse(called)
    }

    @Test
    fun togglePlayerPlaybackReplaysEndedQueueAndPreparesIdleQueue() {
        val ended = RecordingPlayer(Player.STATE_ENDED, playing = false, itemCount = 2)
        togglePlayerPlayback(ended)
        assertEquals(listOf(0 to 0L), ended.seekCalls)
        assertEquals(1, ended.playCalls)

        val idle = RecordingPlayer(Player.STATE_IDLE, playing = false, itemCount = 1)
        togglePlayerPlayback(idle)
        assertEquals(1, idle.prepareCalls)
        assertEquals(1, idle.playCalls)

        val playing = RecordingPlayer(Player.STATE_READY, playing = true, itemCount = 1)
        togglePlayerPlayback(playing)
        assertEquals(1, playing.pauseCalls)
        assertEquals(0, playing.playCalls)
    }

    @Test
    fun togglePreviewPlaybackReplaysEndedTrack() {
        val ended = RecordingPlayer(Player.STATE_ENDED, playing = false, itemCount = 1)
        togglePreviewPlayback(ended)
        assertEquals(1, ended.seekCalls.size)
        assertEquals(0L, ended.seekCalls.first().second)
        assertEquals(1, ended.playCalls)
    }

    @Test
    fun formatDurationClampsNegativeDurationsToZero() {
        assertEquals("0:00", formatDuration(-1L))
        assertEquals("0:00", formatDuration(-5_000L))
        assertEquals("0:00", formatDuration(-3_661_000L))
        assertEquals("0:00", formatDuration(Long.MIN_VALUE))
    }

    @Test
    fun embeddedLyricsReturnsNullOnMissingFileInsteadOfThrowingIoException() {
        val missing = File(context.cacheDir, "does-not-exist-98765.opus")
        missing.delete()
        assertNull(EmbeddedLyrics.read(context, Uri.fromFile(missing)))
    }

    private fun intLe(value: Int) = byteArrayOf(
        value.toByte(), (value ushr 8).toByte(), (value ushr 16).toByte(), (value ushr 24).toByte(),
    )

    private fun vorbisComments(vararg entries: String): ByteArray {
        val out = ByteArrayOutputStream()
        val vendor = "MA".toByteArray(Charsets.UTF_8)
        out.write(intLe(vendor.size)); out.write(vendor)
        out.write(intLe(entries.size))
        for (entry in entries) {
            val bytes = entry.toByteArray(Charsets.UTF_8)
            out.write(intLe(bytes.size)); out.write(bytes)
        }
        return out.toByteArray()
    }

    private fun readBytes(bytes: ByteArray): String? {
        val file = File.createTempFile("lyrics-reg", ".bin", context.cacheDir)
        return try {
            file.writeBytes(bytes)
            EmbeddedLyrics.read(context, Uri.fromFile(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun embeddedLyricsHandlesMultiPacketOggPage() {
        val packet0 = "OpusHead".toByteArray(Charsets.ISO_8859_1) + ByteArray(11)
        val packet1 = "OpusTags".toByteArray(Charsets.ISO_8859_1) + vorbisComments("LYRICS=two packets one page")
        val page = ByteArrayOutputStream().apply {
            write("OggS".toByteArray(Charsets.ISO_8859_1))
            write(0); write(2)
            write(ByteArray(8)); write(intLe(1)); write(intLe(0)); write(ByteArray(4))
            write(2) // two segments, one per packet (< 255 each)
            write(packet0.size); write(packet1.size)
            write(packet0); write(packet1)
        }.toByteArray()
        assertEquals("two packets one page", readBytes(page))
    }

    @Test
    fun embeddedLyricsSkipsLargeFlacPictureBlockBeforeVorbisComments() {
        fun flacBlock(type: Int, payload: ByteArray, last: Boolean): ByteArray {
            val header = byteArrayOf(
                ((if (last) 0x80 else 0) or type).toByte(),
                (payload.size ushr 16).toByte(), (payload.size ushr 8).toByte(), payload.size.toByte(),
            )
            return header + payload
        }
        val hugePicture = ByteArray(1_200_000) // > 1 MB OGG_SCAN_BYTES
        val bytes = "fLaC".toByteArray(Charsets.ISO_8859_1) +
            flacBlock(6, hugePicture, last = false) +
            flacBlock(4, vorbisComments("LYRICS=after hi-res art"), last = true)
        assertEquals("after hi-res art", readBytes(bytes))
    }

    @Test
    fun embeddedLyricsHandlesZeroSizedMp4TrailingBoxes() {
        fun box(type: String, payload: ByteArray, zeroSize: Boolean = false): ByteArray {
            val size = if (zeroSize) 0 else 8 + payload.size
            val header = byteArrayOf(
                (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte(),
            )
            return header + type.toByteArray(Charsets.ISO_8859_1) + payload
        }
        val dataPayload = ByteArray(8) + "zero size lyrics".toByteArray(Charsets.UTF_8)
        val lyr = box("©lyr", box("data", dataPayload, zeroSize = true), zeroSize = true)
        val ilst = box("ilst", lyr, zeroSize = true)
        val meta = box("meta", ByteArray(4) + ilst, zeroSize = true)
        val udta = box("udta", meta, zeroSize = true)
        val moov = box("moov", udta, zeroSize = true)
        val ftyp = box("ftyp", "M4A ".toByteArray(Charsets.ISO_8859_1) + ByteArray(8))
        assertEquals("zero size lyrics", readBytes(ftyp + moov))
    }
}
