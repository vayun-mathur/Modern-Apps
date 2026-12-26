package com.vayunmathur.news.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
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
}
