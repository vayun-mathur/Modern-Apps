package com.vayunmathur.news.platform

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.domain.BinaryFeedParser
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.LocalNews
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.domain.StoryGrouping
import com.vayunmathur.news.network.Networking
import com.vayunmathur.news.seedNewsDb
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies the News startup, chip-switching, bookmark, streaming binary-parse,
 * and FTS4 search performance fixes.
 */
@RunWith(RobolectricTestRunner::class)
class NewsPerformanceTest {
    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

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
    fun cachedFeedExitsLoadingWhileNetworkRefreshIsStillInFlight() {
        seedNewsDb(context)
        val seededJson =
            """
            {"generated_at":"2026-12-13T10:00:00Z","articles":[
              {"title":"Saved startup headline","url":"https://perf.example/saved-1","source":"bbc",
               "published_at":"2026-12-13T09:50:00Z","language":"en"}
            ]}
            """.trimIndent()
        val seeder =
            NewsRepository(
                context,
                fetch = { throw IOException("offline") },
                serverFeedFetch = { seededJson },
            )
        runBlocking { seeder.refresh(SourceCatalog.sources) }

        // Gate the network refresh so it stays blocked during startup.
        val releaseRefresh = CompletableDeferred<Unit>()
        val refreshStarted = CompletableDeferred<Unit>()
        val liveRepo =
            NewsRepository(
                context,
                fetch = { throw IOException("offline") },
                serverFeedBinConditionalFetch = { _, _ ->
                    refreshStarted.complete(Unit)
                    releaseRefresh.await()
                    Networking.BinaryFeedFetch.NotModified()
                },
                serverFeedFetch = { throw IOException("offline") },
            )
        val viewModel = NewsViewModel(context, liveRepo, NewsPrefs(context))
        try {
            await("cached stories should resolve Route.Loading before refresh returns") {
                viewModel.hasLoaded.value &&
                    viewModel.stories.value.any { it.representative.url == "https://perf.example/saved-1" }
            }
            assertTrue(
                !releaseRefresh.isCompleted,
                "hasLoaded must flip true while server refresh is still pending",
            )
        } finally {
            releaseRefresh.complete(Unit)
        }
    }

    @Test
    fun localChipSwitchingUsesPrecomputedSourceSetAndNeverBlocksSubsequentChips() {
        seedNewsDb(context)
        val feedJson =
            """
            {"generated_at":"2026-12-13T11:00:00Z","articles":[
              {"title":"Perf World story","url":"https://perf.example/world-1","source":"bbc",
               "published_at":"2026-12-13T10:50:00Z","language":"en"},
              {"title":"Perf Chicago local","url":"https://perf.example/local-chi","source":"block-club",
               "published_at":"2026-12-13T10:40:00Z","language":"en"},
              {"title":"Perf Tech story","url":"https://perf.example/tech-1","source":"techcrunch",
               "published_at":"2026-12-13T10:30:00Z","language":"en"}
            ]}
            """.trimIndent()
        val repo =
            NewsRepository(
                context,
                fetch = { throw IOException("offline") },
                serverFeedFetch = { feedJson },
            )
        runBlocking { repo.refresh(SourceCatalog.sources) }
        val viewModel = NewsViewModel(context, repo, NewsPrefs(context))
        val collectors = CoroutineScope(Dispatchers.Default)
        collectors.launch { viewModel.bookmarkedUrls.collect {} }
        try {
            await("initial feed did not load") { viewModel.hasLoaded.value }
            viewModel.setLocalLocation("Chicago, Illinois, United States")
            await("location did not apply") {
                viewModel.localLocation.value == "Chicago, Illinois, United States"
            }

            // Rapidly toggle Local -> World -> Technology -> All.
            viewModel.setCategoryFilter(NewsCategory.LOCAL)
            await("Local filter did not show Chicago") {
                viewModel.stories.value.any { it.representative.url == "https://perf.example/local-chi" } &&
                    viewModel.stories.value.none { it.representative.url == "https://perf.example/world-1" }
            }
            viewModel.setCategoryFilter(NewsCategory.WORLD)
            await("World chip did not replace Local") {
                viewModel.stories.value.any { it.representative.url == "https://perf.example/world-1" } &&
                    viewModel.stories.value.none { it.representative.url == "https://perf.example/local-chi" }
            }
            viewModel.setCategoryFilter(NewsCategory.TECHNOLOGY)
            await("Technology chip did not apply") {
                viewModel.stories.value.any { it.representative.url == "https://perf.example/tech-1" } &&
                    viewModel.stories.value.none { it.representative.url == "https://perf.example/world-1" }
            }
            viewModel.setCategoryFilter(null)
            await("All chip did not restore stories") {
                val urls =
                    viewModel.stories.value
                        .map { it.representative.url }
                        .toSet()
                "https://perf.example/world-1" in urls &&
                    "https://perf.example/local-chi" in urls &&
                    "https://perf.example/tech-1" in urls
            }

            // O(1) storyById lookup works immediately.
            val story = viewModel.storyById("https://perf.example/world-1")
            assertNotNull(story)
            assertEquals("Perf World story", story.title)

            // Bookmark toggle updates bookmarkedUrls without bumping feedRevision.
            val revBefore = repo.feedRevision.value
            viewModel.toggleBookmarkByUrl("https://perf.example/world-1", currentBookmarked = false)
            await("bookmark url did not appear") {
                "https://perf.example/world-1" in viewModel.bookmarkedUrls.value
            }
            assertEquals(revBefore, repo.feedRevision.value, "bookmarking must not reload the feed corpus")
        } finally {
            collectors.cancel()
        }
    }

    @Test
    fun binaryFeedStampAndChunkedStreamingMatchFullParse() {
        val raw = encodeTestBinaryFeed(generatedAt = 1_797_000_000L, count = 12)
        val gzipped = gzip(raw)

        assertEquals(1_797_000_000L, BinaryFeedParser.feedStamp(gzipped))

        val full = assertNotNull(BinaryFeedParser.parse(gzipped))
        assertEquals(12, full.articles.size)

        val streamed = mutableListOf<FeedArticle>()
        val chunkSizes = mutableListOf<Int>()
        val stamp =
            runBlocking {
                BinaryFeedParser.parseChunked(gzipped, chunkSize = 5) { chunk ->
                    chunkSizes.add(chunk.size)
                    streamed.addAll(chunk)
                }
            }
        assertEquals(1_797_000_000L, stamp)
        assertEquals(listOf(5, 5, 2), chunkSizes)
        assertEquals(full.articles, streamed)

        // Language-filtered streaming skips non-device languages during ingest.
        val multiLangGzipped = gzip(encodeMultiLanguageBinaryFeed(generatedAt = 1_797_000_001L))
        val enOnly = mutableListOf<FeedArticle>()
        runBlocking {
            BinaryFeedParser.parseChunked(
                bytes = multiLangGzipped,
                chunkSize = 4,
                allowedLanguages = setOf("en"),
            ) { chunk ->
                enOnly.addAll(chunk)
            }
        }
        assertEquals(listOf("https://lang.example/en"), enOnly.map { it.url })
    }

    @Test
    fun inMemoryAndRoomSearchBothFindMatchingArticles() {
        seedNewsDb(context)
        val feedJson =
            """
            {"generated_at":"2026-12-13T12:00:00Z","articles":[
              {"title":"Quantum computing breakthrough announced","url":"https://perf.example/fts-1","source":"bbc",
               "published_at":"2026-12-13T11:50:00Z","language":"en"},
              {"title":"Hyperquantumchip ships today","url":"https://perf.example/like-1","source":"techcrunch",
               "published_at":"2026-12-13T11:40:00Z","language":"en"}
            ]}
            """.trimIndent()
        val repo =
            NewsRepository(
                context,
                fetch = { throw IOException("offline") },
                serverFeedFetch = { feedJson },
            )
        runBlocking {
            repo.refresh(SourceCatalog.sources)
            val snapshot = repo.allArticlesSnapshot()
            // Fast in-memory stub search.
            val memHits = repo.search("quantum", inMemoryArticles = snapshot)
            assertTrue(memHits.any { it.url == "https://perf.example/fts-1" })
            assertTrue(memHits.any { it.url == "https://perf.example/like-1" })
            // Fallback Room query when no in-memory snapshot is passed.
            val roomHits = repo.search("quantumchip")
            assertTrue(roomHits.any { it.url == "https://perf.example/like-1" })
        }
    }

    @Test
    fun localSourceIdsForMatchesLocalNewsRulesAndCaches() {
        val chicago = SourceCatalog.localSourceIdsFor("Chicago, Illinois, United States")
        assertTrue("block-club" in chicago)
        assertTrue("gothamist" !in chicago)
        assertTrue(LocalNews.matches("Chicago, Illinois, United States", "Illinois, United States"))
        assertTrue(!LocalNews.matches("Tbilisi, Georgia", "Atlanta, Georgia, United States"))
        // Story precomputed properties agree across singleton and multi-article stories.
        val stories =
            StoryGrouping.group(
                listOf(
                    FeedArticle(
                        url = "https://perf.example/s1",
                        sourceId = "bbc",
                        title = "First",
                        publishedAtMillis = 1_000L,
                        serverStoryId = "grp",
                        language = "en",
                    ),
                    FeedArticle(
                        url = "https://perf.example/s2",
                        sourceId = "techcrunch",
                        title = "Second",
                        publishedAtMillis = 2_000L,
                        imageUrl = "https://perf.example/img.jpg",
                        serverStoryId = "grp",
                        language = "en",
                    ),
                ),
            )
        assertEquals(1, stories.size)
        assertEquals(2, stories[0].sourceCount)
        assertEquals(1_000L, stories[0].firstSeenMillis)
        assertEquals(2_000L, stories[0].latestMillis)
        assertEquals("https://perf.example/img.jpg", stories[0].heroImageUrl)
    }

    private fun gzip(raw: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(raw) }
        return bos.toByteArray()
    }

    private fun encodeTestBinaryFeed(
        generatedAt: Long,
        count: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()

        fun writeVarint(v: Long) {
            var x = v
            while (true) {
                if ((x and 0x7FL.inv()) == 0L) {
                    out.write(x.toInt())
                    return
                }
                out.write(((x and 0x7FL) or 0x80L).toInt())
                x = x ushr 7
            }
        }

        fun writeZigzag(v: Long) = writeVarint((v shl 1) xor (v shr 63))

        fun writeString(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            writeVarint(b.size.toLong())
            out.write(b)
        }

        out.write("MAN2".toByteArray(Charsets.US_ASCII))
        out.write(2) // version 2
        writeZigzag(generatedAt)
        // sources table (1 entry: bbc)
        writeVarint(1)
        writeString("bbc")
        // languages table (1 entry: en)
        writeVarint(1)
        writeString("en")
        // stories table (empty)
        writeVarint(0)
        // articles
        writeVarint(count.toLong())
        for (i in 0 until count) {
            writeString("Streamed article $i")
            writeString("https://stream.example/a$i")
            writeVarint(0) // source index 0 ("bbc")
            out.write(1) // has published
            writeZigzag(generatedAt - i * 60L)
            out.write(0) // no image
            out.write(0) // not metered
            writeVarint(0) // language index 0 ("en")
            out.write(0) // no story
            out.write(if (i % 2 == 0) 2 else 0) // topics mask
            writeVarint(1) // independent count = 1
        }
        return out.toByteArray()
    }

    private fun encodeMultiLanguageBinaryFeed(generatedAt: Long): ByteArray {
        val out = ByteArrayOutputStream()

        fun writeVarint(v: Long) {
            var x = v
            while (true) {
                if ((x and 0x7FL.inv()) == 0L) {
                    out.write(x.toInt())
                    return
                }
                out.write(((x and 0x7FL) or 0x80L).toInt())
                x = x ushr 7
            }
        }

        fun writeZigzag(v: Long) = writeVarint((v shl 1) xor (v shr 63))

        fun writeString(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            writeVarint(b.size.toLong())
            out.write(b)
        }

        out.write("MAN2".toByteArray(Charsets.US_ASCII))
        out.write(2)
        writeZigzag(generatedAt)
        writeVarint(1)
        writeString("bbc")
        writeVarint(3)
        writeString("en")
        writeString("es")
        writeString("tr")
        writeVarint(0)
        writeVarint(3)
        val entries =
            listOf(
                Triple("English headline", "https://lang.example/en", 0L),
                Triple("Titular en espanol", "https://lang.example/es", 1L),
                Triple("Turkce baslik", "https://lang.example/tr", 2L),
            )
        for ((title, url, langIdx) in entries) {
            writeString(title)
            writeString(url)
            writeVarint(0)
            out.write(1)
            writeZigzag(generatedAt)
            out.write(0)
            out.write(0)
            writeVarint(langIdx)
            out.write(0)
            out.write(0)
            writeVarint(1)
        }
        return out.toByteArray()
    }
}
