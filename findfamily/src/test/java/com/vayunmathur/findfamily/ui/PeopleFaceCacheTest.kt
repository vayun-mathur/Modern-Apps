package com.vayunmathur.findfamily.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.image.DiskCache
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.image.ImageResult
import com.vayunmathur.library.image.MemoryCache
import com.vayunmathur.library.image.fetchers.FetchResult
import com.vayunmathur.library.image.fetchers.Fetcher
import com.vayunmathur.library.image.util.ensureExists
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counting-fake proof that a people's face icon is cached: rendering the
 * same face a second time (and again after memory eviction, from disk)
 * does not refetch its source.
 */
@RunWith(RobolectricTestRunner::class)
class PeopleFaceCacheTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun svgBytes() =
        """<svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 20 20"><rect width="20" height="20" fill="#336699"/></svg>"""
            .toByteArray()

    private fun facePhoto(): String =
        "data:image/svg+xml;base64," + Base64.UrlSafe.encode(svgBytes())

    private class CountingFetcher(private val bytes: ByteArray) : Fetcher {
        var count = 0
        override suspend fun fetch(data: Any?, context: Context): FetchResult? {
            if (data !is ByteArray) return null
            count++
            return FetchResult.Bytes(bytes)
        }
    }

    @Test fun secondRenderOfSameFaceDoesNotRefetch(): Unit = runBlocking {
        val diskDir = File(ctx.cacheDir, "face-cache-${System.nanoTime()}").ensureExists()
        val disk = DiskCache.Builder().directory(diskDir).build()
        val fetcher = CountingFetcher(svgBytes())
        val loader = ImageLoader.Builder(ctx)
            .diskCache(disk)
            .memoryCache(MemoryCache.Builder().build())
            .addFetcher(fetcher)
            .build()
        val photo = facePhoto()
        val request = { peopleFaceRequest(ctx, photo, 40) }

        val first = loader.execute(request())
        assertTrue(first is ImageResult.Success, "first face load failed: $first")
        assertEquals(1, fetcher.count)

        // Second render of the same face: memory hit, no refetch.
        val second = loader.execute(request())
        assertTrue(second is ImageResult.Success)
        assertTrue((second as ImageResult.Success).isFromMemory)
        assertEquals(1, fetcher.count, "second render must not refetch")

        // After memory eviction, a fresh loader over the same disk cache
        // serves the face from disk without refetching either.
        var diskFetches = 0
        val diskLoader = ImageLoader.Builder(ctx)
            .diskCache(disk)
            .memoryCache(MemoryCache.Builder().build())
            .addFetcher(object : Fetcher {
                override suspend fun fetch(data: Any?, context: Context): FetchResult? {
                    diskFetches++
                    return null
                }
            })
            .build()
        val third = diskLoader.execute(request())
        assertTrue(third is ImageResult.Success, "disk face load failed: $third")
        assertEquals(ImageResult.DataSource.DISK, (third as ImageResult.Success).dataSource)
        assertEquals(0, diskFetches, "disk hit must not refetch")
        diskDir.deleteRecursively()
    }

    @Test fun differentFacesUseDifferentCacheKeys() {
        val a = peopleFaceRequest(ctx, facePhoto(), 40)
        val b = peopleFaceRequest(ctx, facePhoto() + "x", 40)
        assertTrue(a.memoryCacheKey != b.memoryCacheKey)
        assertEquals(a.memoryCacheKey, a.diskCacheKey)
        assertEquals(40, a.size?.width)
    }
}
