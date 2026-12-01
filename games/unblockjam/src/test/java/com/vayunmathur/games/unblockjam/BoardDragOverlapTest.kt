package com.vayunmathur.games.unblockjam

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.unblockjam.data.Coord
import com.vayunmathur.games.unblockjam.data.LevelPack
import com.vayunmathur.games.unblockjam.platform.UnblockJamViewModel
import com.vayunmathur.games.unblockjam.ui.components.GameBoard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Two fingers dragging two blocks at once: the board each drag reports is the one from when
 * its finger went down, so the drag that ends second must not put back the block the first
 * drag already moved. The board is fed by the ViewModel exactly as the game screen feeds it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BoardDragOverlapTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        if (LevelPack.packs.isEmpty()) LevelPack.init(app)
    }

    @AfterTest fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun twoFingerDragKeepsBothMoves() {
        val vm = UnblockJamViewModel(app)
        // Original Pack level 16 (index 15): block 4 is 3x1 at (2,4) and can slide right;
        // block 2 is 1x3 at (3,1) and can slide up.
        vm.loadLevel(0, 15)
        rule.setContent {
            val state by vm.uiState.collectAsState()
            Box(Modifier.size(360.dp)) {
                GameBoard(
                    levelData = state.currentLevelData!!,
                    onLevelChanged = vm::onBlockMoved,
                    onLevelWon = vm::onLevelWon,
                    isLevelWon = state.isLevelWon,
                    modifier = Modifier.testTag("board"),
                )
            }
        }
        rule.onNodeWithTag("board").performTouchInput {
            // Finger 0 on block 4's centre (3.5, 4.5) cells; finger 1 on block 2's (3.5, 2.5).
            down(0, Offset(height * 3.5f / 6f, height * 4.5f / 6f))
            down(1, Offset(height * 3.5f / 6f, height * 2.5f / 6f))
            moveBy(0, Offset(height * 1f / 6f, 0f))
            moveBy(1, Offset(0f, -height * 1f / 6f))
            moveBy(0, Offset(height * 0.2f / 6f, 0f))
            moveBy(1, Offset(0f, -height * 0.2f / 6f))
            up(0)
            up(1)
        }
        rule.waitForIdle()
        val blocks =
            vm.uiState.value.currentLevelData!!
                .blocks
        assertEquals(Coord(3, 4), blocks[4].position, "block 4 dragged right one cell")
        assertEquals(Coord(3, 0), blocks[2].position, "block 2 dragged up one cell")
        assertEquals(2, vm.getCurrentMoves())
    }
}
