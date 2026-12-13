package com.vayunmathur.news.data

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.databases
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.network.Networking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Server-primary refresh, fallback decision, all-sources inclusion, and on-device search. */
@RunWith(RobolectricTestRunner::class)
class NewsServerFeedTest {
    @org.junit.Before fun setUp() {
        com.vayunmathur.news.seedNewsDb(ApplicationProvider.getApplicationContext())
    }

    private val serverJson =
        """
        {"generated_at":"2026-11-23T12:00:00Z","articles":[
          {"title":"Server Alpha Volcano","url":"https://srv.example/alpha","source":"bbc",
           "published_at":"2026-11-23T10:00:00Z"},
          {"title":"Server Beta","url":"https://srv.example/beta","source":"guardian",
           "published_at":"2026-11-23T09:00:00Z"}
        ]}
        """.trimIndent()

    private val fallbackUrlset =
        """
        <urlset><url><loc>https://srv.example/fallback-story</loc>
        <news:title>Fallback Story</news:title></url></urlset>
        """.trimIndent()

    private val articleHtml =
        """
        <html><head><meta property="og:title" content="Server Beta"/></head><body><article>
        <p>Deep inside this downloaded body there is a quixotic paragraph about tides and harbours.</p>
        <p>Second paragraph keeps the extraction comfortably above the minimum block count here.</p>
        </article></body></html>
        """.trimIndent()

    // Spec-valid MAN2 binary fixture: generated 1700000200, 1 BBC article https://www.bbc.com/news/a1.
    private val binaryFixtureBytes: ByteArray by lazy {
        Base64.getDecoder().decode(
            "TUFOMgGQx5/VDAEDYmJjAQJlbgEFcy1hYmMBOVNlbmF0ZSBwYXNzZXMgbGFuZG1hcmsgY2xpbWF0ZSBiaWxsIGFmdGVyIGxhdGUtbmlnaHQgdm90ZRtodHRwczovL3d3dy5iYmMuY29tL25ld3MvYTEAAYDEn9UMAAAAAQACAAAB",
        )
    }

    @Test fun refreshPrefersServerFeedAndDoesNotCrawl() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val calls = mutableListOf<String>()
            var serverCalls = 0
            val repo =
                NewsRepository(
                    context,
                    fetch = { url ->
                        calls += url
                        serverJson
                    },
                    serverFeedFetch = {
                        serverCalls++
                        serverJson
                    },
                )
            val failed = repo.refresh(SourceCatalog.sources)
            assertTrue(failed.isEmpty())
            assertEquals(1, serverCalls, "primary path must be the single server-feed fetch")
            assertTrue(calls.isEmpty(), "server feed success must not crawl sources, saw $calls")
            val cached =
                withTimeout(10_000) {
                    repo.articles.first { a ->
                        a.any { it.url == "https://srv.example/alpha" }
                    }
                }
            assertTrue(cached.any { it.title == "Server Alpha Volcano" })
        }

    @Test fun unchangedFeedStampSkipsRepublishAcrossRepositoryInstances() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val prefs = NewsPrefs(context)
            prefs.setServerFeedStamp(null)
            val repo = NewsRepository(context, fetch = { serverJson }, serverFeedFetch = { serverJson }, prefs = prefs)
            repo.refresh(SourceCatalog.sources)
            val first =
                withTimeout(10_000) {
                    repo.articles.first { a -> a.any { it.url == "https://srv.example/alpha" } }
                }
            val fetchedAt = first.first { it.url == "https://srv.example/alpha" }.fetchedAtMillis
            // A fresh repository (cold start) with the persisted stamp must not
            // re-parse/re-write the identical feed: fetchedAt stays untouched.
            val repo2 = NewsRepository(context, fetch = { serverJson }, serverFeedFetch = { serverJson }, prefs = prefs)
            assertTrue(repo2.refresh(SourceCatalog.sources).isEmpty())
            val second = repo2.articles.first { a -> a.any { it.url == "https://srv.example/alpha" } }
            assertEquals(
                fetchedAt,
                second.first { it.url == "https://srv.example/alpha" }.fetchedAtMillis,
                "unchanged generated_at stamp must skip the Room re-publish",
            )
            prefs.setServerFeedStamp(null)
        }

    @Test fun staticFeedUrlIsTheOnlyDistributionCopy() {
        // The contract the server publishes to (location_share_server
        // NEWS_R2_KEY). There is no origin news endpoint and no origin
        // fallback URL: a missing/failing/stale static copy makes
        // fetchServerFeedText throw and the repository crawls on-device.
        assertEquals("https://static.maproj.org/news/v1/news.json", Networking.STATIC_FEED_URL)
        assertTrue(Networking.STATIC_MAX_AGE_MS > 0)
    }

    @Test fun refreshIncludesServerArticlesFromEverySource() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val filterJson =
                """
                {"generated_at":"2026-11-23T12:00:00Z","articles":[
                  {"title":"Filter Kept","url":"https://srv.example/filter-kept","source":"bbc",
                   "published_at":"2026-11-23T10:00:00Z"},
                  {"title":"Filter Also Kept","url":"https://srv.example/filter-dropped","source":"guardian",
                   "published_at":"2026-11-23T09:00:00Z"}
                ]}
                """.trimIndent()
            val repo = NewsRepository(context, fetch = { filterJson }, serverFeedFetch = { filterJson })
            // No enabled-source filter exists: even though only BBC drives
            // the (unused) fallback list, the Guardian server article lands.
            val failed = repo.refresh(listOf(SourceCatalog.byId("bbc")!!))
            assertTrue(failed.isEmpty())
            val cached =
                withTimeout(10_000) {
                    repo.articles.first { a ->
                        a.any {
                            it.url ==
                                "https://srv.example/filter-kept"
                        }
                    }
                }
            assertTrue(cached.any { it.url == "https://srv.example/filter-dropped" })
        }

    @Test fun serverFailureFallsBackToSourceCrawl() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val calls = mutableListOf<String>()
            val repo =
                NewsRepository(
                    context,
                    fetch = { url ->
                        calls += url
                        fallbackUrlset
                    },
                    serverFeedFetch = {
                        calls += "server-feed"
                        throw IOException("static feed unavailable")
                    },
                )
            val bbc = SourceCatalog.byId("bbc")!!.copy(feedUrl = "https://srv.example/fallback.xml")
            val failed = repo.refresh(listOf(bbc))
            assertTrue(failed.isEmpty(), "fallback crawl success must not report failure")
            assertTrue(calls.first() == "server-feed", "server feed must be tried first")
            assertTrue(calls.any { it.endsWith("fallback.xml") }, "fallback must crawl the given source")
            val cached = withTimeout(10_000) { repo.articles.first { a -> a.any { it.title == "Fallback Story" } } }
            assertTrue(cached.any { it.title == "Fallback Story" })
        }

    @Test fun searchRanksTitleHitBeforeDownloadedBodyHit() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo =
                NewsRepository(
                    context,
                    fetch = { url -> if (url.endsWith("/beta")) articleHtml else serverJson },
                    serverFeedFetch = { serverJson },
                )
            repo.refresh(SourceCatalog.sources)
            withTimeout(10_000) { repo.articles.first { a -> a.any { it.url == "https://srv.example/beta" } } }
            // Title hit: "volcano" is only in Alpha's title.
            val titleResults = repo.search("volcano")
            assertEquals("https://srv.example/alpha", titleResults.firstOrNull()?.url)
            // Body hit: download Beta's body, then a body-only term must find it,
            // ranked after a title hit for a shared term is covered in NewsSearchTest.
            repo.articleBody("https://srv.example/beta")
            val bodyResults = repo.search("quixotic")
            assertEquals(listOf("https://srv.example/beta"), bodyResults.map { it.url }.filter { it.endsWith("/beta") })
            // Source-name search finds that source's stubs.
            val sourceResults = repo.search("guardian")
            assertTrue(sourceResults.any { it.url == "https://srv.example/beta" })
        }

    @Test fun binaryFeed304NotModifiedSkipsDownloadParseAndFallback() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val prefs = NewsPrefs(context)
            prefs.setServerFeedStamp(null)
            try {
                val seenHeaders = mutableListOf<Pair<String?, String?>>()
                val etagV1 = "\"feed-v1\""
                val lastModV1 = "Mon, 23 Nov 2026 12:00:00 GMT"
                val repo1 =
                    NewsRepository(
                        context,
                        fetch = { error("crawl must not run on binary server feed") },
                        serverFeedFetch = { error("JSON fallback must not run on binary success") },
                        prefs = prefs,
                        serverFeedBinConditionalFetch = { ifNoneMatch, ifModifiedSince ->
                            seenHeaders += ifNoneMatch to ifModifiedSince
                            Networking.BinaryFeedFetch.Modified(
                                bytes = binaryFixtureBytes,
                                etag = etagV1,
                                lastModified = lastModV1,
                            )
                        },
                    )
                assertTrue(repo1.refresh { error("fallback sources must not be evaluated") }.isEmpty())
                val first =
                    withTimeout(10_000) {
                        repo1.articles.first { a -> a.any { it.url == "https://www.bbc.com/news/a1" } }
                    }
                val fetchedAt = first.first { it.url == "https://www.bbc.com/news/a1" }.fetchedAtMillis
                assertEquals(
                    ServerFeedCacheMeta(stamp = "1700000200", etag = etagV1, lastModified = lastModV1),
                    prefs.serverFeedCacheMeta.first(),
                )

                // Fresh repository (cold start) sends persisted validators and handles 304
                // without downloading body bytes, parsing, or rewriting Room.
                val repo2 =
                    NewsRepository(
                        context,
                        fetch = { error("crawl must not run on 304") },
                        serverFeedFetch = { error("JSON fallback must not run on 304") },
                        prefs = prefs,
                        serverFeedBinConditionalFetch = { ifNoneMatch, ifModifiedSince ->
                            seenHeaders += ifNoneMatch to ifModifiedSince
                            Networking.BinaryFeedFetch.NotModified(etag = etagV1, lastModified = lastModV1)
                        },
                    )
                assertTrue(repo2.refresh { error("fallback sources must not be evaluated on 304") }.isEmpty())
                assertEquals(2, seenHeaders.size)
                assertEquals(etagV1 to lastModV1, seenHeaders[1])
                val second = repo2.articles.first { a -> a.any { it.url == "https://www.bbc.com/news/a1" } }
                assertEquals(
                    fetchedAt,
                    second.first { it.url == "https://www.bbc.com/news/a1" }.fetchedAtMillis,
                    "304 Not Modified must skip Room re-publish",
                )
            } finally {
                prefs.setServerFeedStamp(null)
            }
        }

    @Test fun emptyDbBypassesCachedEtagAndFetchesFullBinaryFeed() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val prefs = NewsPrefs(context)
            val previousDb = synchronized(databases) { databases[NewsDatabase::class] }
            val emptyDb =
                Room
                    .inMemoryDatabaseBuilder(context.applicationContext, NewsDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            synchronized(databases) { databases[NewsDatabase::class] = emptyDb }
            try {
                // Pre-seed stale validators as if DataStore outlived a cleared/fresh DB.
                prefs.setServerFeedCacheMeta(
                    ServerFeedCacheMeta(
                        stamp = "1700000200",
                        etag = "\"stale-etag\"",
                        lastModified = "Mon, 23 Nov 2026 11:00:00 GMT",
                    ),
                )
                var sentIfNoneMatch: String? = "unset"
                var sentIfModifiedSince: String? = "unset"
                val repo =
                    NewsRepository(
                        context,
                        fetch = { error("crawl must not run") },
                        serverFeedFetch = { error("JSON fallback must not run") },
                        prefs = prefs,
                        serverFeedBinConditionalFetch = { ifNoneMatch, ifModifiedSince ->
                            sentIfNoneMatch = ifNoneMatch
                            sentIfModifiedSince = ifModifiedSince
                            Networking.BinaryFeedFetch.Modified(
                                bytes = binaryFixtureBytes,
                                etag = "\"fresh-etag\"",
                                lastModified = "Mon, 23 Nov 2026 12:12:00 GMT",
                            )
                        },
                    )
                assertTrue(repo.refresh(SourceCatalog.sources).isEmpty())
                assertNull(sentIfNoneMatch, "empty DB must not send cached If-None-Match")
                assertNull(sentIfModifiedSince, "empty DB must not send cached If-Modified-Since")
                val cached =
                    withTimeout(10_000) {
                        repo.articles.first { a -> a.any { it.url == "https://www.bbc.com/news/a1" } }
                    }
                assertEquals(1, cached.size)
                assertEquals("\"fresh-etag\"", prefs.serverFeedEtag.first())
            } finally {
                prefs.setServerFeedStamp(null)
                emptyDb.close()
                synchronized(databases) {
                    if (previousDb != null) {
                        databases[NewsDatabase::class] = previousDb
                    } else {
                        databases.remove(NewsDatabase::class)
                    }
                }
            }
        }

    @Test fun binaryFeed200MatchingStampSkipsRepublishAndStoresEtag() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val prefs = NewsPrefs(context)
            prefs.setServerFeedStamp(null)
            try {
                // Seed Room via a plain binary fetch with no ETag, simulating a pre-ETag install.
                val repo1 =
                    NewsRepository(
                        context,
                        fetch = { error("crawl must not run") },
                        serverFeedFetch = { error("JSON fallback must not run") },
                        prefs = prefs,
                        serverFeedBinConditionalFetch = { _, _ ->
                            Networking.BinaryFeedFetch.Modified(bytes = binaryFixtureBytes)
                        },
                    )
                assertTrue(repo1.refresh(SourceCatalog.sources).isEmpty())
                val first =
                    withTimeout(10_000) {
                        repo1.articles.first { a -> a.any { it.url == "https://www.bbc.com/news/a1" } }
                    }
                val fetchedAt = first.first { it.url == "https://www.bbc.com/news/a1" }.fetchedAtMillis
                assertNull(prefs.serverFeedEtag.first())

                // Next cold start gets 200 with the same generated_at stamp plus an ETag:
                // Room is not rewritten, and the ETag is recorded for future 304s.
                val repo2 =
                    NewsRepository(
                        context,
                        fetch = { error("crawl must not run") },
                        serverFeedFetch = { error("JSON fallback must not run") },
                        prefs = prefs,
                        serverFeedBinConditionalFetch = { ifNoneMatch, _ ->
                            assertNull(ifNoneMatch)
                            Networking.BinaryFeedFetch.Modified(
                                bytes = binaryFixtureBytes,
                                etag = "\"learned-etag\"",
                                lastModified = "Mon, 23 Nov 2026 12:00:00 GMT",
                            )
                        },
                    )
                assertTrue(repo2.refresh(SourceCatalog.sources).isEmpty())
                val second = repo2.articles.first { a -> a.any { it.url == "https://www.bbc.com/news/a1" } }
                assertEquals(fetchedAt, second.first { it.url == "https://www.bbc.com/news/a1" }.fetchedAtMillis)
                assertEquals("\"learned-etag\"", prefs.serverFeedEtag.first())
            } finally {
                prefs.setServerFeedStamp(null)
            }
        }
}
