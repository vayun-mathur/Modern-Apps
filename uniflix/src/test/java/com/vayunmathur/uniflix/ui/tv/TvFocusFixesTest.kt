package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import com.vayunmathur.library.tv.TvGrid
import com.vayunmathur.library.tv.tvFullWidth
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.SubtitleTrack
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Focus regressions for the TV picker/dialog/grid fixes (T1-T4, T8). */
@RunWith(RobolectricTestRunner::class)
class TvFocusFixesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertFocused(text: String) {
        composeRule.waitUntil(5_000) {
            runCatching {
                composeRule.onNode(hasText(text) and hasClickAction()).assertIsFocused()
                true
            }.getOrDefault(false)
        }
        composeRule.onNode(hasText(text) and hasClickAction()).assertIsFocused()
    }

    private fun assertCardFocused(index: Int) {
        composeRule.waitUntil(5_000) {
            runCatching {
                composeRule.onAllNodes(hasClickAction())[index].assertIsFocused()
                true
            }.getOrDefault(false)
        }
        composeRule.onAllNodes(hasClickAction())[index].assertIsFocused()
    }

    @Test fun serverPickerFocusesSelectedRow() {
        composeRule.setContent {
            DynamicTheme {
                TvServerPickerDialog(
                    servers = listOf("Alpha", "Beta"),
                    selectedTitle = "Beta",
                    onDismiss = {},
                    onSelect = {},
                )
            }
        }
        assertFocused("Beta")
    }

    @Test fun subtitlePickerFocusesOffWhenNothingSelected() {
        composeRule.setContent {
            DynamicTheme {
                TvSubtitlePickerDialog(
                    subtitles = listOf(SubtitleTrack("en", "English", "https://x/en.vtt")),
                    selected = null,
                    onDismiss = {},
                    onSelect = {},
                )
            }
        }
        assertFocused("Off")
    }

    @Test fun addAddonDialogFocusesUrlField() {
        composeRule.setContent {
            DynamicTheme {
                TvAddAddonDialog(
                    adding = false,
                    onDismiss = {},
                    onConfirm = {},
                    onImportJs = {},
                )
            }
        }
        assertFocused("Addon URL")
    }

    @Test fun addonDetailReorderButtonsCallMoveOps() {
        var ups = 0
        var downs = 0
        val entity = com.vayunmathur.uniflix.data.AddonEntity(
            dbId = 2, manifestUrl = "https://a.example/manifest.json",
            baseUrl = "https://a.example", addonId = "a", name = "Alpha",
            version = "2.0",
        )
        composeRule.setContent {
            DynamicTheme {
                TvAddonDetailContent(
                    row = com.vayunmathur.uniflix.platform.AddonRow(entity, isDefault = false),
                    signingIn = false,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                    onMoveUp = { ups++ },
                    onMoveDown = { downs++ },
                    canMoveUp = true,
                    canMoveDown = true,
                )
            }
        }
        composeRule.onNodeWithContentDescription("Move Alpha up")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithContentDescription("Move Alpha down")
            .performSemanticsAction(SemanticsActions.OnClick)
        kotlin.test.assertEquals(1, ups)
        kotlin.test.assertEquals(1, downs)
    }

    @Test fun addonDetailTestAndRefreshGateWhileRefreshing() {
        val entity = com.vayunmathur.uniflix.data.AddonEntity(
            dbId = 2, manifestUrl = "https://a.example/manifest.json",
            baseUrl = "https://a.example", addonId = "a", name = "Alpha",
            version = "2.0",
        )
        composeRule.setContent {
            DynamicTheme {
                TvAddonDetailContent(
                    row = com.vayunmathur.uniflix.platform.AddonRow(entity, isDefault = false),
                    signingIn = false,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                    refreshing = true,
                    testing = false,
                )
            }
        }
        composeRule.onNode(hasText("Test") and hasClickAction())
            .assertIsNotEnabled()
        composeRule.onNode(hasText("Refresh") and hasClickAction())
            .assertIsNotEnabled()
    }

    @Test fun addAddonDialogShowsAddingState() {
        composeRule.setContent {
            DynamicTheme {
                TvAddAddonDialog(
                    adding = true,
                    onDismiss = {},
                    onConfirm = {},
                    onImportJs = {},
                )
            }
        }
        composeRule.onNodeWithText("Loading…").assertIsDisplayed()
        composeRule.onNode(hasText("Add") and hasClickAction()).assertIsNotEnabled()
    }

    @Test fun usernameNextAdvancesToPassword() {
        val entity = com.vayunmathur.uniflix.data.AddonEntity(
            dbId = 7, manifestUrl = "js:test.plugin",
            baseUrl = "", addonId = "test.plugin", name = "Plugin",
            version = "1.0", kind = "js",
            configJson = "{\"username\":\"viewer@example.com\"}",
        )
        composeRule.setContent {
            DynamicTheme {
                TvAddonDetailContent(
                    row = com.vayunmathur.uniflix.platform.AddonRow(entity, isDefault = false),
                    signingIn = false,
                    onToggleEnabled = {},
                    onToggleDefault = {},
                    onTest = {},
                    onRefresh = {},
                    onRemove = {},
                    onSignIn = { _, _, _ -> },
                    onSignOut = {},
                    onImportJs = {},
                    onSaveConfig = { _, _ -> },
                )
            }
        }
        composeRule.onNodeWithContentDescription("Username or email").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0]
            .performImeAction()
        composeRule.waitUntil(5_000) {
            runCatching {
                composeRule.onNodeWithContentDescription("Password").assertIsFocused()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithContentDescription("Password").assertIsFocused()
    }

    @Test fun gridRestoresFocusToLastItemOnReturn() {
        val posters = listOf("Alpha", "Beta", "Gamma").mapIndexed { index, title ->
            MediaItem(
                tmdbId = index + 1,
                mediaType = MediaType.MOVIE,
                title = title,
                posterPath = null,
            )
        }
        var showGrid by mutableStateOf(true)
        composeRule.setContent {
            DynamicTheme {
                // Mirrors the Nav3 entry saved-state that TvNavigation
                // relies on for rememberSaveable focus restoration.
                val stateHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                if (showGrid) stateHolder.SaveableStateProvider("grid") {
                    val restorer = rememberTvFocusRestorer(
                        itemKeys = posters.map(::mediaKey),
                        firstKey = mediaKey(posters.first()),
                    )
                    TvGrid(columns = 3) {
                        items(posters, key = ::mediaKey) { item ->
                            MediaPosterCard(
                                item = item,
                                onOpen = {},
                                modifier = Modifier.tvGridFocus(mediaKey(item), restorer),
                                onFocus = { restorer.record(mediaKey(item)) },
                            )
                        }
                        tvFullWidth(key = "end-anchor") {}
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertCardFocused(0)
        composeRule.onAllNodes(hasClickAction())[1]
            .performSemanticsAction(SemanticsActions.RequestFocus)
        assertCardFocused(1)
        // Leaving disposes the grid (a pushed Detail/Watch page); returning
        // must land on Beta, not back on the first poster.
        composeRule.runOnUiThread { showGrid = false }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { showGrid = true }
        composeRule.waitForIdle()
        assertCardFocused(1)
    }

    @Test fun qualityPickerFocusesSelectedHeight() {
        composeRule.setContent {
            DynamicTheme {
                TvQualityPickerDialog(
                    heights = listOf(1080, 720),
                    selectedHeight = 720,
                    onDismiss = {},
                    onSelect = {},
                )
            }
        }
        assertFocused("720p")
    }
}

/** Error/empty-state focus on the full pages (needs the hermetic DB plant). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TvFocusFixesPageTest {

    @get:Rule
    val composeRule = createComposeRule()

    @kotlin.test.BeforeTest
    fun setUp() {
        com.vayunmathur.testsupport.FakeAndroidKeyStore.install()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.content.Context>()
        val db = androidx.room3.Room.inMemoryDatabaseBuilder(
            context,
            com.vayunmathur.uniflix.data.UniflixDatabase::class.java,
        ).allowMainThreadQueries().build()
        com.vayunmathur.library.util.databases[
            com.vayunmathur.uniflix.data.UniflixDatabase::class
        ] = db
        com.vayunmathur.uniflix.data.UniflixRepository.resetInstanceForTest()
        com.vayunmathur.uniflix.data.uniflixTransport = {
            throw java.io.IOException("offline test double")
        }
    }

    @kotlin.test.AfterTest
    fun tearDown() {
        com.vayunmathur.uniflix.data.uniflixTransport = null
    }

    private fun assertFocused(text: String) {
        composeRule.waitUntil(15_000) {
            runCatching {
                composeRule.onNode(hasText(text) and hasClickAction()).assertIsFocused()
                true
            }.getOrDefault(false)
        }
        composeRule.onNode(hasText(text) and hasClickAction()).assertIsFocused()
    }

    private fun waitForText(text: String) {
        try {
            composeRule.waitUntil(30_000) {
                composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val texts = mutableListOf<String>()
            fun collect(node: androidx.compose.ui.semantics.SemanticsNode) {
                if (node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text)) {
                    texts += node.config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                        .joinToString("|") { it.text }
                }
                node.children.forEach(::collect)
            }
            collect(composeRule.onRoot().fetchSemanticsNode())
            println("DBGTEXTS ${texts.joinToString(" // ")}")
            throw e
        }
    }

    @Test fun detailFailureFocusesBack() {
        val stack = com.vayunmathur.library.util.NavBackStack<TvRoute>(
            arrayOf(TvRoute.Home, TvRoute.Detail("movie", 42)),
        )
        composeRule.setContent {
            DynamicTheme { TvDetailPage(backStack = stack, mediaType = "movie", tmdbId = 42) }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Detail failed to load.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertFocused("Back")
    }

    @Test fun addonDetailNotFoundFocusesBack() {
        val stack = com.vayunmathur.library.util.NavBackStack<TvRoute>(
            arrayOf(TvRoute.Addons, TvRoute.AddonDetail(99)),
        )
        composeRule.setContent {
            DynamicTheme { TvAddonDetailPage(backStack = stack, addonDbId = 99) }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Addon not found.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertFocused("Back")
    }

    @Test fun watchNoAddonsFocusesAddonManager() {
        val stack = com.vayunmathur.library.util.NavBackStack<TvRoute>(
            arrayOf(TvRoute.Home, TvRoute.Watch("movie", 1, 0, 0)),
        )
        composeRule.setContent {
            DynamicTheme {
                TvWatchPage(backStack = stack, mediaType = "movie", tmdbId = 1, season = 0, episode = 0)
            }
        }
        waitForText("Open addon manager")
        assertFocused("Open addon manager")
    }

    @Test fun watchNoAddonsPushesAddonManager() {
        val stack = com.vayunmathur.library.util.NavBackStack<TvRoute>(
            arrayOf(TvRoute.Home, TvRoute.Watch("movie", 1, 0, 0)),
        )
        composeRule.setContent {
            DynamicTheme {
                TvWatchPage(backStack = stack, mediaType = "movie", tmdbId = 1, season = 0, episode = 0)
            }
        }
        waitForText("Open addon manager")
        composeRule.onNode(hasText("Open addon manager") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        // Pushed: Back from the manager returns to the player route.
        kotlin.test.assertEquals(TvRoute.Addons, stack.backStack.last())
        kotlin.test.assertEquals(
            TvRoute.Watch("movie", 1, 0, 0),
            stack.backStack[stack.backStack.lastIndex - 1],
        )
    }

    @Test fun detailSeasonRowReachesLaterSeasons() {
        val seasonsJson = (1..12).joinToString(",") { n ->
            """{"season_number":$n,"name":"Season $n","episode_count":1}"""
        }
        com.vayunmathur.uniflix.data.uniflixTransport = { url ->
            when {
                url.contains("/tv/7/season/") ->
                    com.vayunmathur.uniflix.data.fakeHttpResponse(
                        200,
                        """{"episodes":[{"episode_number":1,"name":"Pilot","overview":""}]}""",
                    )
                url.contains("/tv/7") ->
                    com.vayunmathur.uniflix.data.fakeHttpResponse(
                        200,
                        """{"id":7,"name":"Long Show","overview":"o","seasons":[$seasonsJson]}""",
                    )
                else -> com.vayunmathur.uniflix.data.fakeHttpResponse(404, "{}")
            }
        }
        val stack = com.vayunmathur.library.util.NavBackStack<TvRoute>(
            arrayOf(TvRoute.Home, TvRoute.Detail("tv", 7)),
        )
        composeRule.setContent {
            DynamicTheme { TvDetailPage(backStack = stack, mediaType = "tv", tmdbId = 7) }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Season 1").fetchSemanticsNodes().isNotEmpty()
        }
        // Walk right with the D-pad: the season row must scroll later
        // seasons into composition instead of clipping them off-screen.
        repeat(14) {
            composeRule.onRoot().performKeyInput {
                keyDown(androidx.compose.ui.input.key.Key.DirectionRight)
                keyUp(androidx.compose.ui.input.key.Key.DirectionRight)
            }
        }
        composeRule.waitForIdle()
        kotlin.test.assertTrue(
            composeRule.onAllNodesWithText("Season 12").fetchSemanticsNodes().isNotEmpty(),
            "later seasons must be reachable by DPAD",
        )
    }
}
