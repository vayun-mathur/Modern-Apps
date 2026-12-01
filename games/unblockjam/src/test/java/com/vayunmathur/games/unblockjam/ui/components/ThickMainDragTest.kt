package com.vayunmathur.games.unblockjam.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.unblockjam.data.Block
import com.vayunmathur.games.unblockjam.data.Coord
import com.vayunmathur.games.unblockjam.data.Dimension
import com.vayunmathur.games.unblockjam.data.LevelData
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
class ThickMainDragTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun draggingThickMainIntoLowerRowWallDoesNotWin() {
        var changed: LevelData? = null
        var won = 0
        val level =
            LevelData(
                id = "thick-drag",
                dimension = Dimension(6, 6),
                exit = Coord(6, 2),
                blocks =
                    listOf(
                        Block(Coord(0, 2), Dimension(3, 2), false),
                        Block(Coord(5, 3), Dimension(1, 1), true),
                    ),
                optimalMoves = 1,
            )
        rule.setContent {
            Box(Modifier.size(360.dp)) {
                GameBoard(level, { changed = it }, { won++ }, isLevelWon = false, modifier = Modifier.testTag("board"))
            }
        }
        rule.onNodeWithTag("board").performTouchInput {
            swipe(Offset(height * 1.5f / 6f, height * 3f / 6f), Offset(width * 0.97f, height * 3f / 6f), 400)
        }
        assertEquals(0, won, "thick main must not drive through the wall on its lower row")
        val result = assertNotNull(changed)
        assertEquals(Coord(2, 2), result.blocks[0].position)
    }
}
