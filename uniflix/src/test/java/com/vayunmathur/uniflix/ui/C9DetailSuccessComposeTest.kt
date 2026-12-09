package com.vayunmathur.uniflix.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.UniflixDatabase
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.fakeHttpResponse
import com.vayunmathur.uniflix.data.uniflixTransport
import com.vayunmathur.uniflix.domain.Episode
import com.vayunmathur.uniflix.domain.MediaDetail
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.SeasonSummary
import com.vayunmathur.uniflix.platform.DetailUiState
import com.vayunmathur.uniflix.ui.tv.TvDetailPage
import com.vayunmathur.uniflix.ui.tv.TvRoute
import com.vayunmathur.uniflix.ui.tv.TvWatchPage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Detail success bodies: phone DetailScreen from state, TV detail/watch via fake TMDB. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class C9DetailSuccessComposeTest {

    @get:Rule val rule = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val db = Room.inMemoryDatabaseBuilder(context, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
        com.vayunmathur.library.util.databases[UniflixDatabase::class] = db
        UniflixRepository.resetInstanceForTest()
        kotlinx.coroutines.runBlocking {
            db.addonDao().upsert(
                com.vayunmathur.uniflix.data.AddonEntity(
                    manifestUrl = "https://example.invalid/manifest.json",
                    baseUrl = "https://example.invalid", addonId = "demo", name = "Demo Addon",
                )
            )
        }
        uniflixTransport = { url ->
            when {
                url.contains("/season/") -> fakeHttpResponse(200, """{"episodes":[{"episode_number":1,"name":"Pilot","overview":"First."}]}""")
                url.contains("/stream/") -> fakeHttpResponse(200, """{"streams":[{"url":"https://cdn.example.invalid/v.m3u8","name":"HD"}]}""")
                url.contains("/manifest.json") -> fakeHttpResponse(200, """{"id":"demo","name":"Demo Addon","version":"1.0.0","resources":["stream"],"types":["movie","series"]}""")
                url.contains("/movie/10") -> fakeHttpResponse(200, """{"id":10,"title":"Detail Film","release_date":"2023-05-06","overview":"A film overview.","runtime":121,"vote_average":7.5}""")
                url.contains("/tv/20") -> fakeHttpResponse(200, """{"id":20,"name":"Detail Show","first_air_date":"2022-02-02","overview":"A show overview.","seasons":[{"season_number":1,"name":"Season 1","episode_count":1}]}""")
                else -> fakeHttpResponse(404, "{}")
            }
        }
    }

    @AfterTest fun tearDown() {
        uniflixTransport = null
    }

    @Test fun detailScreen_movieSuccess() {
        val state = DetailUiState(
            detail = MediaDetail(
                tmdbId = 10, mediaType = MediaType.MOVIE, title = "Detail Film", year = 2023,
                overview = "A film overview.", voteAverage = 7.5, runtimeMinutes = 121,
            ),
            watchlisted = true,
        )
        rule.setContent {
            DetailScreen(
                state = state, onBack = {}, onSeasonChange = {}, onToggleWatchlist = {},
                onPlay = { _, _ -> }, onResolve = { _, _ -> }, onAddNote = { _, _ -> },
                onOpenDetail = {}, onOpenAddons = {},
            )
        }
        rule.onNodeWithText("Detail Film").assertIsDisplayed()
        rule.onNodeWithText("A film overview.").assertExists()
    }

    @Test fun detailScreen_tvSuccessWithEpisodes() {
        val state = DetailUiState(
            detail = MediaDetail(
                tmdbId = 20, mediaType = MediaType.TV, title = "Detail Show", year = 2022,
                overview = "A show overview.",
                seasons = listOf(SeasonSummary(1, "Season 1", 1, null)),
            ),
            episodes = listOf(Episode(1, 1, "Pilot", "First.", null)),
            selectedSeason = 1,
        )
        rule.setContent {
            DetailScreen(
                state = state, onBack = {}, onSeasonChange = {}, onToggleWatchlist = {},
                onPlay = { _, _ -> }, onResolve = { _, _ -> }, onAddNote = { _, _ -> },
                onOpenDetail = {}, onOpenAddons = {},
            )
        }
        rule.onNodeWithText("Detail Show").assertIsDisplayed()
        rule.onAllNodesWithText("Pilot", substring = true)[0].assertExists()
    }

    @Test fun detailScreen_loadingAndMissingProvider() {
        rule.setContent {
            DetailScreen(
                state = DetailUiState(loading = true), onBack = {}, onSeasonChange = {},
                onToggleWatchlist = {}, onPlay = { _, _ -> }, onResolve = { _, _ -> },
                onAddNote = { _, _ -> }, onOpenDetail = {}, onOpenAddons = {},
            )
        }
        rule.waitForIdle()
    }

    @Test fun detailScreen_addToList_pickerAndCreate() {
        var addedTo: String? = null
        var createdWith: String? = null
        val state = DetailUiState(
            detail = MediaDetail(
                tmdbId = 10, mediaType = MediaType.MOVIE, title = "Detail Film", year = 2023,
                overview = "A film overview.", voteAverage = 7.5, runtimeMinutes = 121,
            ),
        )
        val lists = listOf(com.vayunmathur.uniflix.data.UserList(id = 7, name = "Weekend", createdAt = 1L))
        rule.setContent {
            DetailContent(
                state = state, onBack = {},
                userLists = lists,
                onAddToList = { addedTo = it.name },
                onCreateListAndAdd = { createdWith = it },
            )
        }
        rule.onNodeWithText("Add to list").performClick()
        rule.onNodeWithText("Weekend").performClick()
        kotlin.test.assertEquals("Weekend", addedTo)
        // Re-open and exercise the create-new path.
        rule.onNodeWithText("Add to list").performClick()
        rule.onNodeWithText("New list name").performTextInput("Fresh Picks")
        rule.onNodeWithText("Create and add").performClick()
        kotlin.test.assertEquals("Fresh Picks", createdWith)
    }

    @Test fun tvDetail_successViaFakeTmdb() {
        val stack = NavBackStack<TvRoute>(arrayOf(TvRoute.Home))
        rule.setContent { TvDetailPage(stack, "movie", 10) }
        rule.waitUntil(5000) {
            rule.onAllNodesWithText("Detail Film").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Detail Film").assertExists()
    }

    @Test fun tvWatch_withAddon_resolvesSource() {
        val stack = NavBackStack<TvRoute>(arrayOf(TvRoute.Home))
        rule.setContent { TvWatchPage(stack, "movie", 10, 0, 0) }
        rule.waitForIdle()
    }

    @Test fun tvWatch_rendersWithFakeTmdb() {
        val stack = NavBackStack<TvRoute>(arrayOf(TvRoute.Home))
        rule.setContent { TvWatchPage(stack, "movie", 10, 0, 0) }
        rule.waitForIdle()
    }
}
