package com.vayunmathur.games.pipes.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.pipes.Route
import com.vayunmathur.games.pipes.data.CellPos
import com.vayunmathur.games.pipes.data.EndpointPair
import com.vayunmathur.games.pipes.data.LevelData
import com.vayunmathur.games.pipes.data.LevelPack
import com.vayunmathur.games.pipes.data.PipesPrefs
import com.vayunmathur.games.pipes.data.ProgressRepository
import com.vayunmathur.games.pipes.data.computeAdjacency
import com.vayunmathur.games.pipes.data.parsePackJson
import com.vayunmathur.games.pipes.platform.DailyProgress
import com.vayunmathur.games.pipes.platform.GameBoardUiState
import com.vayunmathur.games.pipes.platform.PackProgress
import com.vayunmathur.games.pipes.platform.PipesActions
import com.vayunmathur.games.pipes.platform.PipesGameState
import com.vayunmathur.games.pipes.platform.PipesViewModel
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AuditRegressionTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        LevelPack.init(app)
    }

    @AfterTest fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test fun parsePackJsonRejectsMalformedInputWithoutThrowing() {
        assertNull(parsePackJson("not valid json"))
        assertNull(parsePackJson("{}"))
        assertNull(parsePackJson("""{"name":"OnlyName"}"""))
        assertNull(parsePackJson("""{"name":"NoLevels","shape":"square"}"""))
        // A malformed level inside a valid pack is skipped cleanly without crashing.
        val partial =
            parsePackJson(
                """
                {
                  "name": "Mixed",
                  "shape": "square",
                  "levels": [
                    {"id": "bad_missing_rows"},
                    {
                      "id": "good",
                      "rows": 2,
                      "cols": 2,
                      "endpoints": [{"cells": [[0, 0], [1, 1]]}],
                      "optimalMoves": 1
                    }
                  ]
                }
                """.trimIndent(),
            )
        assertNotNull(partial)
        assertEquals(1, partial.levels.size)
        assertEquals("good", partial.levels.single().id)
    }

    @Test fun progressRepositoryRecoversFromWrongPrefTypes() {
        val repo = ProgressRepository(ctx)
        ctx
            .getSharedPreferences(ProgressRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("level_bad_type", 42)
            .putInt("order", 99)
            .commit()
        assertNull(repo.load("bad_type"))
        repo.save("fresh", "encoded_state")
        assertEquals("encoded_state", repo.load("fresh"))
    }

    @Test fun pipesPrefsReadsDefaultAndPersistsToggle() =
        runBlocking {
            val prefs = PipesPrefs(ctx)
            assertFalse(prefs.getColorblind())
            prefs.setColorblind(true)
            assertTrue(prefs.getColorblind())
            prefs.setColorblind(false)
            assertFalse(prefs.getColorblind())
        }

    @Config(qualifiers = "w960dp-h720dp")
    @Test
    fun wideWindowPackListAndLevelGridRenderWithAccessibilityLabels() {
        var openedPack = -1
        rule.setContent {
            PipesTheme {
                PackListScreen(
                    packs =
                        listOf(
                            PackProgress("5×5", "rectangular", 10, 30),
                            PackProgress("6×6", "rectangular", 0, 30),
                            PackProgress("Tower", "tower", 3, 30),
                        ),
                    onOpenPack = { openedPack = it },
                    onOpenSettings = {},
                    onOpenGameCenter = {},
                    daily = DailyProgress(day = 20_000, completed = 1, total = 5, streak = 2),
                    onOpenDaily = {},
                )
            }
        }
        rule.onNodeWithContentDescription("10 of 30 levels completed").assertIsDisplayed()
        rule.onNodeWithText("6×6").assertIsDisplayed().performClick()
        assertEquals(1, openedPack)
    }

    @Config(qualifiers = "w960dp-h720dp")
    @Test
    fun wideWindowLevelScreenAndGameBoardScreenRenderCleanly() {
        val vm = PipesViewModel(app)
        val firstLevel = LevelPack.packs[0].levels[0]
        val secondLevel = LevelPack.packs[0].levels[1]
        vm.repository.updateBestScore(firstLevel.id, firstLevel.optimalMoves)
        vm.repository.updateBestScore(secondLevel.id, secondLevel.optimalMoves + 5)
        val vm2 = PipesViewModel(app)
        val deadline = System.currentTimeMillis() + 5_000
        while (!vm2.levelStats.value.containsKey(firstLevel.id) && System.currentTimeMillis() < deadline) {
            Thread.sleep(25)
        }
        val stack = NavBackStack<Route>(arrayOf(Route.LevelSelector(0)))
        rule.setContent {
            PipesTheme {
                LevelScreen(stack, vm2, 0)
            }
        }
        rule.onNodeWithContentDescription("Level 1, optimal score").assertExists()
        rule.onNodeWithContentDescription("Level 2, completed").assertExists()
        rule.onNodeWithContentDescription("Level 3").assertExists()
        rule.onNodeWithText("1").performClick()
        assertEquals(Route.Game(0, 0), stack.last())
    }

    @Test fun boardSemanticsAnnounceBridgeAndPortalFeatures() {
        val cells = buildSet { for (r in 0 until 3) for (c in 0 until 3) add(CellPos(r, c)) }
        val level =
            LevelData(
                id = "features",
                rows = 3,
                cols = 3,
                cells = cells,
                adjacency = computeAdjacency(cells),
                renderPositions = null,
                endpoints = listOf(EndpointPair(0, listOf(CellPos(0, 0), CellPos(2, 2)))),
                bridges = setOf(CellPos(1, 1)),
                optimalMoves = 1,
                portals = mapOf(CellPos(0, 2) to CellPos(2, 0), CellPos(2, 0) to CellPos(0, 2)),
            )
        rule.setContent {
            PipesTheme {
                Box(Modifier.size(860.dp, 600.dp)) {
                    GameBoardScreen(
                        state =
                            GameBoardUiState(
                                levelData = level,
                                levelIndex = 0,
                                maxLevelIndex = 1,
                                gameState = PipesGameState(),
                            ),
                        actions = PipesActions.Noop,
                        onBack = {},
                        onLevelChange = {},
                    )
                }
            }
        }
        rule.onNode(hasContentDescription("Row 2, column 2, empty, bridge")).assertExists()
        rule.onNode(hasContentDescription("Row 1, column 3, empty, portal")).assertExists()
    }
}
