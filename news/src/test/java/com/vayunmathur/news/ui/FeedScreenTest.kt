package com.vayunmathur.news.ui

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.platform.NewsViewModel
import com.vayunmathur.news.seedNewsDb
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.io.IOException
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Feed screen chrome: the search field IS the top app bar (no "News"
 * title), saved/settings stay reachable as bar actions (there is no
 * Sources entry point — Settings is a separate surface), and typing/clearing
 * drives the same hoisted query state as before. The repository fetch
 * always fails, so the feed stays empty and no network is touched; the
 * 250ms debounce runs on the main looper, advanced via the shadow clock.
 */
@RunWith(RobolectricTestRunner::class)
class FeedScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun viewModel(): NewsViewModel {
        val context = ApplicationProvider.getApplicationContext<Application>()
        seedNewsDb(context)
        val repository =
            NewsRepository(
                context,
                fetch = { throw IOException("offline") },
                serverFeedFetch = { throw IOException("offline") },
            )
        return NewsViewModel(context, repository, NewsPrefs(context))
    }

    private fun setFeed(
        onOpenSaved: () -> Unit = {},
        onOpenSettings: () -> Unit = {},
    ) {
        val viewModel = viewModel()
        rule.setContent {
            FeedScreen(
                viewModel = viewModel,
                onOpenArticle = {},
                onOpenSaved = onOpenSaved,
                onOpenSettings = onOpenSettings,
            )
        }
        rule.waitForIdle()
    }

    @Test fun searchBarIsTheTopAppBar_noNewsTitle() {
        setFeed()
        // The search field occupies the top bar; the "News" title is gone.
        rule.onNodeWithText("Search").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("News").fetchSemanticsNodes().size)
        // Saved/Settings navigation remains reachable; no Sources
        // entry point remains anywhere on the feed.
        rule.onNodeWithContentDescription("Saved").assertIsDisplayed()
        rule.onNodeWithContentDescription("Settings").assertIsDisplayed()
        assertEquals(
            0,
            rule.onAllNodesWithText("Sources").fetchSemanticsNodes().size,
        )
        // No Latest / Top-stories mode switch exists: the feed has one ordering.
        assertEquals(0, rule.onAllNodesWithText("Top stories").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("Latest").fetchSemanticsNodes().size)
    }

    @Test fun typingShowsClear_clearRestoresFeed() {
        setFeed()
        rule.onNodeWithText("Search").performTextInput("gamma")
        rule.waitForIdle()
        // Clear affordance appears once the query is non-empty.
        rule.onNodeWithContentDescription("Close").assertIsDisplayed()
        // Let the 250ms debounce fire; results replace the feed content.
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        org.robolectric.Shadows
            .shadowOf(Looper.getMainLooper())
            .idle()
        rule.waitForIdle()
        rule.onNodeWithText("No matching articles.").assertIsDisplayed()
        // Clearing returns to feed mode: placeholder back, source chips back.
        // (Asserted this way, not via the empty-feed text: the shared test DB
        // may hold articles from repository tests in a full-suite run.)
        rule.onNodeWithContentDescription("Close").performClick()
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("All").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Search").assertIsDisplayed()
        rule.onNodeWithText("All").assertIsDisplayed()
    }

    private fun setLocalEmpty(
        location: String?,
        onOpenSettings: () -> Unit = {},
    ) {
        rule.setContent {
            FeedContent(
                stories = emptyList(),
                searchStories = emptyList(),
                cachedByUrl = emptyMap(),
                isRefreshing = false,
                refreshFailed = false,
                categoryFilter = com.vayunmathur.news.domain.NewsCategory.LOCAL,
                localLocation = location,
                searchQuery = "",
                onSearchQueryChange = {},
                onRefresh = {},
                onCategoryFilterChange = {},
                onToggleBookmark = {},
                onOpenSaved = {},
                onOpenStory = {},
                onOpenSettings = onOpenSettings,
            )
        }
    }

    @Test fun localWithoutLocationSaysItIsEmptyUntilSet() {
        var openedSettings = 0
        setLocalEmpty(null, onOpenSettings = { openedSettings++ })
        rule.onNodeWithText("Set your location in Settings for local news.").assertIsDisplayed()
        rule.onNodeWithText("Open Settings").assertIsDisplayed().performClick()
        assertEquals(1, openedSettings)
    }

    @Test fun localWithLocationButNoNewsNamesThePlace() {
        setLocalEmpty("Chicago, Illinois, United States")
        rule.onNodeWithText("No news from Chicago, Illinois, United States yet.").assertIsDisplayed()
    }

    @Test fun topBarActionsNavigate() {
        var saved = 0
        var settings = 0
        setFeed(onOpenSaved = { saved++ }, onOpenSettings = { settings++ })
        rule.onNodeWithContentDescription("Saved").performClick()
        rule.onNodeWithContentDescription("Settings").performClick()
        assertEquals(1, saved)
        assertEquals(1, settings)
    }

    @Test fun loadingScreenRendersChromeWithoutEmptyState() {
        var saved = 0
        var settings = 0
        rule.setContent {
            NewsLoadingScreen(
                onOpenSaved = { saved++ },
                onOpenSettings = { settings++ },
            )
        }
        rule.onNodeWithText("Search").assertIsDisplayed()
        rule.onNodeWithText("All").assertIsDisplayed()
        rule.onNodeWithContentDescription("Saved").performClick()
        rule.onNodeWithContentDescription("Settings").performClick()
        assertEquals(1, saved)
        assertEquals(1, settings)
        assertEquals(0, rule.onAllNodesWithText("No articles yet", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun viewModelHasLoadedFlipsTrueEvenWhenEmpty() {
        val vm = viewModel()
        rule.waitUntil(timeoutMillis = 5_000) {
            org.robolectric.Shadows
                .shadowOf(Looper.getMainLooper())
                .idle()
            vm.hasLoaded.value
        }
        assertEquals(true, vm.hasLoaded.value)
    }
}
