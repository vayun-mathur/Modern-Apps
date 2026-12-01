package com.vayunmathur.library.image

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.image.util.ensureExists
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression: two [ByteArray] payloads with the same encoded length and the
 * same first 16 bytes must not share a cache key. Real images satisfy both
 * conditions routinely (identical format headers, equal lengths), so the old
 * prefix-sampled key served the first image for the second.
 */
@RunWith(RobolectricTestRunner::class)
class ByteArrayCacheKeyCollisionTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun svgBytes(fill: String) =
        ("""<svg xmlns="http://www.w3.org/2000/svg" width="20" height="10" viewBox="0 0 20 10">""" +
            """<rect width="20" height="10" fill="$fill"/></svg>""")
            .toByteArray()

    private fun freshDisk(name: String): DiskCache {
        val dir = File(ctx.cacheDir, "bytes-key-$name-${System.nanoTime()}").ensureExists()
        return DiskCache(dir, 4 * 1024 * 1024)
    }

    private fun request(data: ByteArray) =
        ImageRequest.Builder(ctx).data(data).size(Size(20, 10)).build()

    @Test fun `distinct byte arrays sharing prefix and length do not collide in memory cache`(): Unit = runBlocking {
        val first = svgBytes("#101010")
        val second = svgBytes("#202020")
        // Preconditions of the old collision: equal length, equal 16-byte prefix, different payloads.
        assertEquals(first.size, second.size)
        assertTrue(first.take(16).toByteArray().contentEquals(second.take(16).toByteArray()))
        assertFalse(first.contentEquals(second))

        val loader = ImageLoader.Builder(ctx)
            .diskCache(freshDisk("memory"))
            .memoryCache(MemoryCache.Builder().build())
            .build()

        val firstResult = loader.execute(request(first))
        assertTrue(firstResult is ImageResult.Success)

        val secondResult = loader.execute(request(second))
        assertTrue(secondResult is ImageResult.Success)
        assertFalse(
            secondResult.isFromMemory,
            "second payload must not be served from the first payload's memory entry",
        )
        assertTrue(
            secondResult.bitmap !== firstResult.bitmap,
            "second payload must decode its own bitmap, not reuse the first payload's",
        )

        // The identical payload still hits its own entry.
        val againResult = loader.execute(request(first.copyOf()))
        assertTrue(againResult is ImageResult.Success)
        assertTrue(againResult.isFromMemory)
        assertTrue(againResult.bitmap === firstResult.bitmap)
    }

    @Test fun `distinct byte arrays sharing prefix and length do not collide on disk cache`(): Unit = runBlocking {
        val first = svgBytes("#101010")
        val second = svgBytes("#202020")
        val disk = freshDisk("disk")

        val writer = ImageLoader.Builder(ctx)
            .diskCache(disk)
            .memoryCache(MemoryCache.Builder().build())
            .build()
        assertTrue(writer.execute(request(first)) is ImageResult.Success)

        // A fresh loader (empty memory) over the same disk cache must not be
        // handed the first payload's raw bytes for the second payload.
        val reader = ImageLoader.Builder(ctx)
            .diskCache(disk)
            .memoryCache(MemoryCache.Builder().build())
            .build()
        val result = reader.execute(request(second))
        assertTrue(result is ImageResult.Success)
        assertEquals(ImageResult.DataSource.NETWORK, result.dataSource)

        // And the first payload is still served from disk by that reader.
        val diskResult = reader.execute(request(first))
        assertTrue(diskResult is ImageResult.Success)
        assertEquals(ImageResult.DataSource.DISK, diskResult.dataSource)
    }
}
