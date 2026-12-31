package com.vayunmathur.news.platform

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.seedNewsDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies that saving/bookmarking an uncached article immediately persists the
 * bookmark and kicks off background offline extraction so it opens cleanly when
 * offline later, while failing gracefully when already offline.
 */
@RunWith(RobolectricTestRunner::class)
class NewsViewModelBookmarkPrefetchTest {
    private val storyUrl = "https://srv.example/offline-save-story"

    private val serverJson =
        """
        {"generated_at":"2026-11-23T12:00:00Z","articles":[
          {"title":"Saved Story Headline","url":"$storyUrl","source":"bbc",
           "published_at":"2026-11-23T11:00:00Z"}
        ]}
        """.trimIndent()

    private val articleHtml =
        """
        <html><head><meta property="og:title" content="Saved Story Headline"/></head><body><article>
        <p>First substantial paragraph of the saved article downloaded automatically in the background when bookmarked
        from the feed so the extracted prose comfortably exceeds the usable body threshold.</p>
        <p>Second substantial paragraph ensuring the extracted body stays well above the minimum character floor and
        opens cleanly in the offline reader without triggering AMP variant requests.</p>
        </article></body></html>
        """.trimIndent()

    private fun idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun await(
        description: String,
        predicate: () -> Boolean,
    ) {
        repeat(100) {
            idle()
            if (predicate()) return
            Thread.sleep(50)
        }
        assertTrue(predicate(), description)
    }

    @Test
    fun savingUncachedArticleDownloadsAndCachesBodyForOfflineReading() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        seedNewsDb(context)
        val online = AtomicBoolean(true)
        val fetchCount = AtomicInteger(0)
        val repository =
            NewsRepository(
                context,
                fetch = { url ->
                    fetchCount.incrementAndGet()
                    if (!online.get()) throw IOException("offline")
                    if (url == storyUrl) articleHtml else throw IOException("404")
                },
                serverFeedFetch = { serverJson },
            )
        runBlocking { repository.refresh() }
        val viewModel = NewsViewModel(context, repository, NewsPrefs(context))
        val collectors = CoroutineScope(Dispatchers.Default)
        collectors.launch { viewModel.bookmarkedUrls.collect {} }
        try {
            await("initial corpus did not load") { viewModel.hasLoaded.value }
            // Save from feed/story without ever opening the reader first.
            viewModel.toggleBookmarkByUrl(storyUrl, currentBookmarked = false)
            await("bookmark was not persisted") { storyUrl in viewModel.bookmarkedUrls.value }
            await("background prefetch did not cache article body") { repository.bodyRevision.value > 0L }
            assertEquals(1, fetchCount.get())

            // Now go completely offline and open the saved article in Reader.
            online.set(false)
            viewModel.openArticle(storyUrl)
            await("saved article did not open offline from Room cache") { viewModel.readerBody.value != null }
            assertFalse(viewModel.readerError.value)
            val body = viewModel.readerBody.value
            assertNotNull(body)
            assertEquals("Saved Story Headline", body.title)
            assertEquals(2, body.blocks.size)
            assertEquals(1, fetchCount.get(), "offline open must not hit the network")
        } finally {
            collectors.cancel()
        }
    }

    @Test
    fun savingArticleWhileOfflineStillPersistsBookmarkGracefully() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        seedNewsDb(context)
        val repository =
            NewsRepository(
                context,
                fetch = { throw IOException("offline") },
                serverFeedFetch = { serverJson },
            )
        runBlocking { repository.refresh() }
        val viewModel = NewsViewModel(context, repository, NewsPrefs(context))
        val collectors = CoroutineScope(Dispatchers.Default)
        collectors.launch { viewModel.bookmarkedUrls.collect {} }
        try {
            await("initial corpus did not load") { viewModel.hasLoaded.value }
            viewModel.toggleBookmarkByUrl(storyUrl, currentBookmarked = false)
            await("bookmark was not persisted while offline") { storyUrl in viewModel.bookmarkedUrls.value }
            assertTrue(runBlocking { repository.isBookmarked(storyUrl) })
        } finally {
            collectors.cancel()
        }
    }
}
