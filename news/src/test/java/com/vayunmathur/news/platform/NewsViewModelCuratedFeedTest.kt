package com.vayunmathur.news.platform

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.domain.CuratedFeedQuery
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.ParseResult
import com.vayunmathur.news.seedNewsDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ViewModel seam tests for curated boolean feeds, live match counting, author filtering, and persistence. */
@RunWith(RobolectricTestRunner::class)
class NewsViewModelCuratedFeedTest {
    private val fixedNowMs = Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()

    private val serverJson =
        """
        {"generated_at":"2026-12-27T12:00:00Z","articles":[
          {"title":"CuratedWorld Summit","url":"https://curated.example/world","source":"bbc",
           "published_at":"2026-12-27T10:00:00Z","story_id":"cur-world"},
          {"title":"CuratedTech Silicon","url":"https://curated.example/tech","source":"techcrunch",
           "published_at":"2026-12-27T09:00:00Z","story_id":"cur-tech","topics":["technology"]},
          {"title":"CuratedScience Probe","url":"https://curated.example/sci","source":"stat",
           "published_at":"2026-12-20T08:00:00Z","story_id":"cur-sci","topics":["science"]}
        ]}
        """.trimIndent()

    private val techHtml =
        "<html><head><title>CuratedTech Silicon</title>" +
            "<meta name=\"author\" content=\"By Grace Hopper\"></head><body><article>" +
            "<p>Deterministic silicon benchmark article paragraph long enough for extraction.</p>" +
            "<p>Second deterministic paragraph ensuring extracted body exceeds minimum length.</p>" +
            "</article></body></html>"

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

    @Test fun createSelectEditAndDeleteCuratedFeedFiltersStories() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        seedNewsDb(context)
        val prefs = NewsPrefs(context)
        val repository =
            NewsRepository(
                context,
                fetch = { techHtml },
                serverFeedFetch = { serverJson },
                prefs = prefs,
            )
        runBlocking {
            prefs.setCuratedFeeds(emptyList())
            repository.refresh()
            repository.articleBody("https://curated.example/tech")
        }
        val handle = SavedStateHandle()
        val viewModel = NewsViewModel(context, repository, prefs, handle, clockMillis = { fixedNowMs })
        val collectors = CoroutineScope(Dispatchers.Default)
        collectors.launch { viewModel.articles.collect {} }
        try {
            val ours =
                setOf(
                    "https://curated.example/world",
                    "https://curated.example/tech",
                    "https://curated.example/sci",
                )
            await("corpus did not load") {
                viewModel.articles.value
                    .map { it.url }
                    .containsAll(ours)
            }

            // Live match count preview against loaded corpus.
            val parsedTechOrWorld =
                assertIs<ParseResult.Success>(
                    CuratedFeedQuery.parse("source=bbc OR (topic=tech AND author=hopper)"),
                )
            await("cached byline not yet observed") {
                viewModel.countCuratedFeedMatches(parsedTechOrWorld.expr, fixedNowMs) >= 2
            }

            // Save creates and selects the feed, filtering stories immediately.
            val feedId =
                viewModel.saveCuratedFeed(
                    id = null,
                    name = "BBC or Hopper",
                    query = "source=bbc OR (topic=tech AND author=hopper)",
                )
            assertEquals(feedId, viewModel.activeCuratedFeedId.value)
            assertNull(viewModel.categoryFilter.value)
            await("curated filter did not narrow feed") {
                val visible =
                    viewModel.articles.value
                        .map { it.url }
                        .filter { it in ours }
                        .toSet()
                visible == setOf("https://curated.example/world", "https://curated.example/tech")
            }

            // SavedStateHandle restores active curated feed id across VM recreation.
            val restored = NewsViewModel(context, repository, prefs, handle)
            assertEquals(feedId, restored.activeCuratedFeedId.value)

            // Selecting a category chip clears curated feed selection.
            viewModel.setCategoryFilter(NewsCategory.SCIENCE)
            assertNull(viewModel.activeCuratedFeedId.value)

            // Re-selecting and editing updates query in place.
            viewModel.selectCuratedFeed(feedId)
            viewModel.saveCuratedFeed(
                id = feedId,
                name = "Only Hopper",
                query = "author=hopper AND age<=24h",
            )
            await("edited curated feed did not update filtered stories") {
                val visible =
                    viewModel.articles.value
                        .map { it.url }
                        .filter { it in ours }
                visible == listOf("https://curated.example/tech")
            }

            // Deleting the active curated feed clears selection and restores All.
            viewModel.deleteCuratedFeed(feedId)
            assertNull(viewModel.activeCuratedFeedId.value)
            await("deleting curated feed did not restore full feed") {
                viewModel.articles.value
                    .map { it.url }
                    .containsAll(ours)
            }
        } finally {
            collectors.cancel()
        }
    }
}
