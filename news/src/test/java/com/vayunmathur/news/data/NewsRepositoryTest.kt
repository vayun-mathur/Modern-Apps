package com.vayunmathur.news.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Repository over Room (in the test DB) with fake fetch seams: no network.
 * Covers static-feed refresh, off-main execution, failure handling, and on-device
 * article body extraction + caching.
 */
@RunWith(RobolectricTestRunner::class)
class NewsRepositoryTest {
    @org.junit.Before fun setUp() {
        com.vayunmathur.news.seedNewsDb(ApplicationProvider.getApplicationContext())
    }

    private val feedJson =
        """
        {"generated_at":"2026-11-23T12:00:00Z","articles":[
          {"title":"Fake Story","url":"https://fake.example/story","source":"bbc",
           "published_at":"2026-11-23T10:00:00Z"}
        ]}
        """.trimIndent()

    private val articleHtml =
        """
        <html><head><meta property="og:title" content="Fake Story"/></head><body><article>
        <p>This is the body of the fake story, long enough to count as real article prose here.</p>
        <p>And a second paragraph so the extracted body has more than one block to return.</p>
        </article></body></html>
        """.trimIndent()

    private fun fakeArticleFetch(calls: MutableList<String>): suspend (String) -> String =
        { url ->
            calls += url
            when {
                url.endsWith("/story") -> articleHtml
                else -> throw IOException("404")
            }
        }

    @Test
    fun articleBodyExtractsAndCaches() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val calls = mutableListOf<String>()
            val repo =
                NewsRepository(
                    context,
                    fakeArticleFetch(calls),
                    serverFeedFetch = { throw IOException("offline") },
                )
            val body = repo.articleBody("https://fake.example/story")
            assertEquals("Fake Story", body.title)
            assertEquals(2, body.blocks.size)
            val callsAfterFirst = calls.size
            repo.articleBody("https://fake.example/story")
            assertEquals(callsAfterFirst, calls.size, "second read must come from the Room cache")
        }

    @Test
    fun cachedArticlesEmitWithoutRefresh() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo =
                NewsRepository(
                    context,
                    fetch = { error("article fetch must not run during refresh") },
                    serverFeedFetch = { feedJson },
                )
            assertTrue(repo.refresh())
            // No refresh in flight: the Room cache alone must serve the feed.
            val cached = repo.articles.first { it.isNotEmpty() }
            assertTrue(cached.any { it.title == "Fake Story" })
        }

    @Test
    fun feedFetchRunsOffMainThread() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val mainThreadName = Thread.currentThread().name
            val seenThreads = java.util.Collections.synchronizedList(mutableListOf<String>())
            val repo =
                NewsRepository(
                    context,
                    fetch = { error("article fetch must not run during refresh") },
                    serverFeedFetch = {
                        seenThreads += Thread.currentThread().name
                        feedJson
                    },
                )
            assertTrue(repo.refresh())
            assertTrue(seenThreads.isNotEmpty())
            assertTrue(
                seenThreads.none { it == mainThreadName },
                "feed fetch/parse must not run on the main thread, saw $seenThreads",
            )
        }

    @Test
    fun failingStaticFeedReturnsFalseWithoutThrowing() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo =
                NewsRepository(
                    context,
                    fetch = { error("article fetch must not run when static feed fails") },
                    serverFeedFetch = { throw IOException("offline") },
                )
            assertFalse(repo.refresh())
        }

    @Test
    fun articleBodyFollowsAdvertisedAmpHtmlLinkWhenCanonicalIsStub() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val calls = mutableListOf<String>()
            val canonicalStub =
                """
                <html><head>
                  <meta property="og:title" content="AMP Story"/>
                  <link rel="amphtml" href="https://amp.fake.example/amp-story"/>
                </head><body><div id="root"></div></body></html>
                """.trimIndent()
            val ampBody =
                """
                <html><head><meta property="og:title" content="AMP Story"/></head><body><article>
                <p>The AMP version carries the complete first paragraph of the report with full details for readers.</p>
                <p>A second full paragraph continues the story with quotes, context, and closing observations.</p>
                </article></body></html>
                """.trimIndent()
            val repo =
                NewsRepository(
                    context,
                    fetch = { url ->
                        calls += url
                        when (url) {
                            "https://fake.example/stub-story" -> canonicalStub
                            "https://amp.fake.example/amp-story" -> ampBody
                            else -> throw IOException("404")
                        }
                    },
                    serverFeedFetch = { throw IOException("offline") },
                )
            val extracted = repo.articleBody("https://fake.example/stub-story")
            assertEquals("AMP Story", extracted.title)
            assertEquals(2, extracted.blocks.size)
            assertTrue("https://amp.fake.example/amp-story" in calls)
        }

    private val longArticleHtml =
        """
        <html><head><meta property="og:title" content="Fake Story"/></head><body><article>
        <p>This is the opening paragraph of the fake story, written with enough detail and prose length to comfortably
        exceed the minimum usable article extraction threshold without triggering AMP variant retries.</p>
        <p>And a second substantial paragraph continues the report with additional context, quotes, and details so the
        extracted body has two complete blocks cached in Room for offline reading.</p>
        </article></body></html>
        """.trimIndent()

    @Test
    fun prefetchArticleBodyDownloadsAndCachesForOfflineReading() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            var online = true
            val fetchCount = AtomicInteger(0)
            val url = "https://fake.example/prefetch-story"
            val repo =
                NewsRepository(
                    context,
                    fetch = { requested ->
                        fetchCount.incrementAndGet()
                        if (!online) throw IOException("offline")
                        if (requested == url) longArticleHtml else throw IOException("404")
                    },
                    serverFeedFetch = { throw IOException("offline") },
                )
            repo.clearCache()
            assertTrue(repo.prefetchArticleBody(url))
            assertEquals(1, fetchCount.get())

            // Simulate going offline: the saved article opens cleanly from Room.
            online = false
            val cached = repo.articleBody(url)
            assertEquals("Fake Story", cached.title)
            assertEquals(2, cached.blocks.size)
            assertEquals(1, fetchCount.get(), "offline read must use cached body without hitting network")
        }

    @Test
    fun prefetchArticleBodyFailsGracefullyWhenOffline() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo =
                NewsRepository(
                    context,
                    fetch = { throw IOException("offline") },
                    serverFeedFetch = { throw IOException("offline") },
                )
            repo.clearCache()
            assertFalse(repo.prefetchArticleBody("https://fake.example/offline-story"))
        }

    @Test
    fun concurrentPrefetchAndArticleBodyDeduplicateInFlightFetch() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val fetchStarted = CompletableDeferred<Unit>()
            val allowFinish = CompletableDeferred<Unit>()
            val fetchCount = AtomicInteger(0)
            val url = "https://fake.example/dedup-story"
            val repo =
                NewsRepository(
                    context,
                    fetch = {
                        fetchCount.incrementAndGet()
                        fetchStarted.complete(Unit)
                        allowFinish.await()
                        longArticleHtml
                    },
                    serverFeedFetch = { throw IOException("offline") },
                )
            repo.clearCache()
            val first =
                async(kotlinx.coroutines.Dispatchers.Default) {
                    repo.prefetchArticleBody(url)
                }
            fetchStarted.await()
            val second =
                async(kotlinx.coroutines.Dispatchers.Default) {
                    repo.articleBody(url)
                }
            // Give `second` a moment to register on the in-flight deferred before releasing the fetch.
            kotlinx.coroutines.delay(50)
            allowFinish.complete(Unit)

            assertTrue(first.await())
            assertEquals("Fake Story", second.await().title)
            assertEquals(1, fetchCount.get(), "concurrent callers must share a single in-flight fetch")
        }
}
