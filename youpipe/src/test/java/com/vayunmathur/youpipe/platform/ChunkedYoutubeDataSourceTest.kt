package com.vayunmathur.youpipe.platform

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChunkedYoutubeDataSourceTest {
    private fun deterministicBytes(size: Int): ByteArray = ByteArray(size) { i -> ((i * 53 + 11) and 0xFF).toByte() }

    private class FakeRangeUpstreamDataSource(
        private val backing: ByteArray,
    ) : DataSource {
        val openedSpecs = mutableListOf<DataSpec>()
        val registeredListeners = mutableListOf<TransferListener>()
        var openCount = 0
        var closeCount = 0

        private var activeUri: Uri? = null
        private var slice: ByteArray = ByteArray(0)
        private var offset: Int = 0

        override fun addTransferListener(transferListener: TransferListener) {
            registeredListeners.add(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            openedSpecs.add(dataSpec)
            openCount++
            activeUri = dataSpec.uri
            val rangeParam = dataSpec.uri.getQueryParameter("range")
            slice =
                if (rangeParam != null) {
                    val (s, e) = rangeParam.split('-').map { it.toInt() }
                    val clampedStart = s.coerceAtLeast(0)
                    val clampedEnd = minOf(e, backing.size - 1)
                    if (clampedStart > clampedEnd || clampedStart >= backing.size) {
                        ByteArray(0)
                    } else {
                        backing.copyOfRange(clampedStart, clampedEnd + 1)
                    }
                } else {
                    val start = dataSpec.position.toInt().coerceIn(0, backing.size)
                    val end =
                        if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                            backing.size
                        } else {
                            minOf(backing.size, start + dataSpec.length.toInt())
                        }
                    backing.copyOfRange(start, end)
                }
            offset = 0
            return slice.size.toLong()
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (length == 0) return 0
            if (this.offset >= slice.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, 64 * 1024, slice.size - this.offset)
            System.arraycopy(slice, this.offset, buffer, offset, count)
            this.offset += count
            return count
        }

        override fun getUri(): Uri? = activeUri

        override fun close() {
            closeCount++
            activeUri = null
            slice = ByteArray(0)
            offset = 0
        }
    }

    private fun readAll(dataSource: DataSource): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        while (true) {
            val n = dataSource.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    @Test
    fun openEndedFiveAndHalfMiBGoogleVideoStream_issuesThreeBoundedRangeRequestsAndReturnsExactBytes() {
        val totalSize = (5 * 1024 * 1024) + (512 * 1024) // 5.5 MiB = 5_767_168
        val payload = deterministicBytes(totalSize)
        val upstream = FakeRangeUpstreamDataSource(payload)
        val ds = ChunkedYoutubeDataSource(upstream)

        val streamUrl =
            "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=137&clen=$totalSize&expire=9999999999"
        val spec =
            DataSpec
                .Builder()
                .setUri(streamUrl.toUri())
                .setHttpRequestHeaders(
                    mapOf(
                        "User-Agent" to "CustomYTAgent/1.0",
                        "Origin" to "https://www.youtube.com",
                        "Referer" to "https://www.youtube.com",
                    ),
                ).build()

        val reportedLength = ds.open(spec)
        val readBytes = readAll(ds)
        ds.close()

        assertEquals(totalSize.toLong(), reportedLength)
        assertContentEquals(payload, readBytes)
        assertEquals(
            listOf("0-2097151", "2097152-4194303", "4194304-5767167"),
            upstream.openedSpecs.map { it.uri.getQueryParameter("range") },
        )
        // Upstream chunk specs must reset position=0 & length=UNSET so DefaultHttpDataSource
        // does not emit a conflicting HTTP Range header alongside &range=start-end.
        upstream.openedSpecs.forEach { chunkSpec ->
            assertEquals(0L, chunkSpec.position)
            assertEquals(C.LENGTH_UNSET.toLong(), chunkSpec.length)
            assertEquals("CustomYTAgent/1.0", chunkSpec.httpRequestHeaders["User-Agent"])
            assertEquals("https://www.youtube.com", chunkSpec.httpRequestHeaders["Origin"])
            assertEquals("https://www.youtube.com", chunkSpec.httpRequestHeaders["Referer"])
            assertFalse(chunkSpec.httpRequestHeaders.keys.any { it.equals("Range", ignoreCase = true) })
        }
        assertEquals(upstream.openCount, upstream.closeCount)
    }

    @Test
    fun midStreamSeek_startsDirectlyAtExactSeekOffsetRangeChunk() {
        val totalSize = (5 * 1024 * 1024) + (512 * 1024) // 5_767_168
        val payload = deterministicBytes(totalSize)
        val upstream = FakeRangeUpstreamDataSource(payload)
        val ds = ChunkedYoutubeDataSource(upstream)
        val streamUrl = "https://rr2---sn-abc.googlevideo.com/videoplayback?itag=137&clen=$totalSize"

        // Initial open at 0, read one small buffer, then close and seek to 3_000_000.
        ds.open(DataSpec(streamUrl.toUri()))
        val probe = ByteArray(1024)
        assertTrue(ds.read(probe, 0, probe.size) > 0)
        ds.close()

        upstream.openedSpecs.clear()

        val seekPos = 3_000_000L
        val seekSpec =
            DataSpec
                .Builder()
                .setUri(streamUrl.toUri())
                .setPosition(seekPos)
                .build()
        val remaining = ds.open(seekSpec)
        val seekedBytes = readAll(ds)
        ds.close()

        assertEquals(totalSize.toLong() - seekPos, remaining)
        assertContentEquals(payload.copyOfRange(seekPos.toInt(), totalSize), seekedBytes)
        assertEquals(
            listOf("3000000-5097151", "5097152-5767167"),
            upstream.openedSpecs.map { it.uri.getQueryParameter("range") },
        )
    }

    @Test
    fun nonGoogleVideoUrl_passesStraightThroughUntouchedInOneRequest() {
        val payload = deterministicBytes(5 * 1024 * 1024)
        val upstream = FakeRangeUpstreamDataSource(payload)
        val ds = ChunkedYoutubeDataSource(upstream)
        val url = "https://cdn.example.com/media/video.mp4"

        val reportedLength = ds.open(DataSpec(url.toUri()))
        val readBytes = readAll(ds)
        ds.close()

        assertEquals(payload.size.toLong(), reportedLength)
        assertContentEquals(payload, readBytes)
        assertEquals(1, upstream.openedSpecs.size)
        val singleUri = upstream.openedSpecs.single().uri
        assertEquals(url, singleUri.toString())
    }

    @Test
    fun boundedSmallRequestAndLiveStream_passThroughUntouchedAndPropagateTransferListener() {
        val payload = deterministicBytes(128 * 1024)
        val upstream = FakeRangeUpstreamDataSource(payload)
        val ds = ChunkedYoutubeDataSource(upstream)
        val listener: TransferListener =
            object : TransferListener {
                override fun onTransferInitializing(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean,
                ) = Unit

                override fun onTransferStart(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean,
                ) = Unit

                override fun onBytesTransferred(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean,
                    bytesTransferred: Int,
                ) = Unit

                override fun onTransferEnd(
                    source: DataSource,
                    dataSpec: DataSpec,
                    isNetwork: Boolean,
                ) = Unit
            }
        ds.addTransferListener(listener)
        assertEquals(listOf(listener), upstream.registeredListeners)

        // 1. Bounded <= 4 MiB request on googlevideo.com passes through untouched.
        val vodUrl = "https://rr1---sn-a.googlevideo.com/videoplayback?itag=137&clen=5767168"
        val boundedSpec =
            DataSpec
                .Builder()
                .setUri(vodUrl.toUri())
                .setPosition(0L)
                .setLength(64L * 1024L)
                .build()
        ds.open(boundedSpec)
        val boundedBytes = readAll(ds)
        ds.close()

        assertEquals(64 * 1024, boundedBytes.size)
        assertEquals(1, upstream.openedSpecs.size)
        val boundedUri = upstream.openedSpecs.single().uri
        assertEquals(vodUrl, boundedUri.toString())

        // 2. Live googlevideo.com stream passes through untouched.
        upstream.openedSpecs.clear()
        val liveUrl = "https://rr1---sn-a.googlevideo.com/videoplayback?live=1&itag=95"
        ds.open(DataSpec(liveUrl.toUri()))
        val liveBytes = readAll(ds)
        ds.close()

        assertContentEquals(payload, liveBytes)
        assertEquals(1, upstream.openedSpecs.size)
        val liveUri = upstream.openedSpecs.single().uri
        assertEquals(liveUrl, liveUri.toString())
    }

    @Test
    fun openEndedGoogleVideoWithoutClen_chunksAndStopsOnShortFinalChunk() {
        val totalSize = (4 * 1024 * 1024) + (256 * 1024) // 4.25 MiB, no clen= param
        val payload = deterministicBytes(totalSize)
        val upstream = FakeRangeUpstreamDataSource(payload)
        val ds = ChunkedYoutubeDataSource(upstream)
        val url = "https://rr4---sn-abc.googlevideo.com/videoplayback?itag=140"

        val reportedLength = ds.open(DataSpec(url.toUri()))
        val readBytes = readAll(ds)
        ds.close()

        assertEquals(C.LENGTH_UNSET.toLong(), reportedLength)
        assertContentEquals(payload, readBytes)
        assertEquals(
            listOf("0-2097151", "2097152-4194303", "4194304-6291455"),
            upstream.openedSpecs.map { it.uri.getQueryParameter("range") },
        )
    }
}
