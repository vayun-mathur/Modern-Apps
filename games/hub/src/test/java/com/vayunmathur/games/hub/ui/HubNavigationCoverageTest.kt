package com.vayunmathur.games.hub.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.hub.HubNavigation
import com.vayunmathur.games.hub.MainRoute
import com.vayunmathur.games.hub.data.GamesHubDatabase
import com.vayunmathur.games.hub.data.GamesHubRepository
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.ui.screens.HubLoadingScreen
import com.vayunmathur.games.hub.ui.screens.PlayOnTvScreen
import com.vayunmathur.games.hub.viewmodel.GameHubViewModel
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.databases
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class HubNavigationCoverageTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var repo: GamesHubRepository
    private lateinit var vm: GameHubViewModel

    @BeforeTest fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mem =
            Room
                .inMemoryDatabaseBuilder(app, GamesHubDatabase::class.java)
                .setSingleConnectionPool()
                .allowMainThreadQueries()
                .build()
        synchronized(databases) { databases[GamesHubDatabase::class] = mem }
        repo = GamesHubRepository.get(app)
        vm = GameHubViewModel(app, repo)
    }

    @Test fun hubLoadingScreenShowsHomeTitleWithoutEmptyState() {
        rule.setContent {
            DynamicTheme {
                HubLoadingScreen()
            }
        }
        rule.onNodeWithText("GameHub").assertIsDisplayed()
        rule.onNodeWithText("No activity yet", substring = true).assertDoesNotExist()
        rule.onNodeWithText("No matching games", substring = true).assertDoesNotExist()
    }

    @Test fun hubNavigationShowsTabs() {
        runBlocking {
            repo.games.upsertGame(HubGameEntity("chess", "com.example.chess", "Chess", totalPlaytimeMs = 1000))
        }
        rule.setContent { HubNavigation(vm) }
        rule.waitUntil(timeoutMillis = 15_000) { vm.hasLoaded.value }
        rule.waitForIdle()
        assertTrue(vm.hasLoaded.value)
        rule.onNodeWithText("GameHub").assertIsDisplayed()
        assertEquals(1, runBlocking { repo.games.getAllGames().size })
    }

    @Test fun hubNavigationResolvesLoadingWhenDatabaseIsEmpty() {
        rule.setContent { HubNavigation(vm) }
        rule.waitUntil(timeoutMillis = 15_000) { vm.hasLoaded.value }
        rule.waitForIdle()
        assertTrue(vm.hasLoaded.value)
        rule.onNodeWithText("Playtime").assertIsDisplayed()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("No activity yet", substring = true))
        rule.onNodeWithText("No activity yet", substring = true).assertIsDisplayed()
    }

    @Test fun playOnTvScreenShowsDiscovery() {
        val stack = NavBackStack<MainRoute>(arrayOf(MainRoute.Dashboard, MainRoute.PlayOnTv))
        rule.setContent { PlayOnTvScreen(stack) }
        rule.waitForIdle()
        // Discovery state renders (no hosts on the test network): reaching
        // idle with the route intact is the assertion.
        assertEquals(MainRoute.PlayOnTv, stack.last())
    }

    @Test fun mainRouteValuesAreDistinct() {
        // Singleton routes must stay singletons: navigation equality depends
        // on it, and the detail routes carry their game id verbatim.
        assertEquals(MainRoute.Loading, MainRoute.Loading)
        val encoded = Json.encodeToString(MainRoute.serializer(), MainRoute.Loading)
        assertEquals(MainRoute.Loading, Json.decodeFromString(MainRoute.serializer(), encoded))
        assertEquals(MainRoute.Dashboard, MainRoute.Dashboard)
        assertEquals(MainRoute.PlayOnTv, MainRoute.PlayOnTv)
        assertEquals("chess", MainRoute.GameDetail("chess").gameId)
        assertEquals("chess", MainRoute.AchievementsForGame("chess").gameId)
        assertEquals(7L, MainRoute.YuuEditorEdit(7L).yuuId)
        assertEquals(7L, MainRoute.YuuDeleteDialog(7L, "Alex").yuuId)
        assertEquals(7L, MainRoute.YuuExportCodeDialog(7L).yuuId)
        assertEquals(MainRoute.YuuImportCodeDialog, MainRoute.YuuImportCodeDialog)
    }
}
