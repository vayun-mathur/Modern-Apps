package com.vayunmathur.games.unblockjam.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.unblockjam.data.Coord
import com.vayunmathur.games.unblockjam.data.LevelPack
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class UnblockJamMoveGuardsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun noOpOffAxisAndPostWinMovesAreIgnored() {
        LevelPack.init(app)
        val vm = UnblockJamViewModel(app)
        vm.loadLevel(0, 0)
        val initial = vm.uiState.value.currentLevelData!!

        // A fixed wall block must never be relocated even if reported by a stale move.
        val wallPack = LevelPack.packs.indexOfFirst { p -> p.levels.any { l -> l.blocks.any { it.fixed } } }
        if (wallPack >= 0) {
            val wallLevelIdx = LevelPack.packs[wallPack].levels.indexOfFirst { l -> l.blocks.any { it.fixed } }
            vm.loadLevel(wallPack, wallLevelIdx)
            val wallLevel = vm.uiState.value.currentLevelData!!
            val fixedIdx = wallLevel.blocks.indexOfFirst { it.fixed }
            val fixedBlock = wallLevel.blocks[fixedIdx]
            val shiftedWalls =
                wallLevel.blocks.toMutableList().apply {
                    val nextX = (fixedBlock.position.x + 1) % wallLevel.dimension.width
                    this[fixedIdx] = fixedBlock.copy(position = Coord(nextX, fixedBlock.position.y))
                }
            vm.onBlockMoved(wallLevel.copy(blocks = shiftedWalls, lastMovedBlockIndex = fixedIdx))
            assertEquals(
                wallLevel.blocks,
                vm.uiState.value.currentLevelData
                    ?.blocks,
            )
            assertEquals(0, vm.uiState.value.history.size)
            vm.loadLevel(0, 0)
        }

        // Make one real legal move, win the level, and verify a late rollback matching history.last() is ignored.
        val moved =
            (0 until initial.blocks.size).firstNotNullOf { idx ->
                val b = initial.blocks[idx]
                val deltas = if (b.isHorizontal()) listOf(1 to 0, -1 to 0) else listOf(0 to 1, 0 to -1)
                deltas.firstNotNullOfOrNull { (dx, dy) ->
                    (stepBlock(initial, idx, dx, dy) as? StepResult.Moved)?.level
                }
            }
        vm.onBlockMoved(moved)
        assertEquals(1, vm.uiState.value.history.size)

        vm.onLevelWon()
        val wonBoard = vm.uiState.value.currentLevelData!!
        // Sending initial (which equals history.last()) after win must not mutate the won board or drop history.
        vm.onBlockMoved(initial.copy(lastMovedBlockIndex = moved.lastMovedBlockIndex))
        assertEquals(
            wonBoard.blocks,
            vm.uiState.value.currentLevelData
                ?.blocks,
        )
        assertEquals(1, vm.uiState.value.history.size)
    }
}
