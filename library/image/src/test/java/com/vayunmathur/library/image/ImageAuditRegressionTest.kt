package com.vayunmathur.library.image

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.image.fetchers.FetchResult
import com.vayunmathur.library.image.fetchers.Fetcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class ImageAuditRegressionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun imageLoaderPropagatesCancellationFromFetcher() {
        val cancellingFetcher =
            object : Fetcher {
                override suspend fun fetch(
                    data: Any?,
                    context: Context,
                ): FetchResult? = throw CancellationException("caller cancelled")
            }
        val loader =
            ImageLoader
                .Builder(context)
                .addFetcher(cancellingFetcher)
                .build()
        try {
            assertFailsWith<CancellationException> {
                runBlocking {
                    loader.execute(ImageRequest.Builder(context).data("custom://cancel").build())
                }
            }
        } finally {
            loader.shutdown()
        }
    }

    @Test
    fun diskCacheHandlesRegularFileUsedAsCacheDirWithoutCrashing() {
        val blockingFile =
            File(context.cacheDir, "disk-cache-not-a-dir").apply {
                deleteRecursively()
                writeText("not a directory")
            }
        try {
            val cache = DiskCache(blockingFile, 1024L)
            assertNull(cache.get("missing"))
            cache.put("k", byteArrayOf(1, 2, 3))
            cache.remove("k")
            cache.clear()
        } finally {
            blockingFile.delete()
        }
    }
}
