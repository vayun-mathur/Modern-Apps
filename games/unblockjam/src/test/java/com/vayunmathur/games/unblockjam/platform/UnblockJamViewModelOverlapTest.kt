package com.vayunmathur.games.unblockjam.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.unblockjam.data.Block
import com.vayunmathur.games.unblockjam.data.Coord
import com.vayunmathur.games.unblockjam.data.LevelData
import com.vayunmathur.games.unblockjam.data.LevelPack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Two games can be in flight at once on the board: a second finger's drag (or a step) commits
 * while an earlier drag is still being dragged, and that earlier drag then reports a board it
 * built when it started. The reports must be rebuilt on the board as it stands: the older
 * report used to replace the whole board and silently take the intervening move back out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UnblockJamViewModelOverlapTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        if (LevelPack.packs.isEmpty()) LevelPack.init(app)
    }

    @AfterTest fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun overlaps(
        a: Block,
        b: Block,
    ): Boolean =
        a.position.x < b.position.x + b.dimension.width &&
            a.position.x + a.dimension.width > b.position.x &&
            a.position.y < b.position.y + b.dimension.height &&
            a.position.y + a.dimension.height > b.position.y

    private fun step(
        level: LevelData,
        index: Int,
        dx: Int,
        dy: Int,
    ): StepResult.Moved? = stepBlock(level, index, dx, dy) as? StepResult.Moved

    private val directions = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    /** One legal one-cell step of block [index] of [level], if it has one. */
    private fun legalStep(
        level: LevelData,
        index: Int,
    ): StepResult.Moved? = directions.firstNotNullOfOrNull { (dx, dy) -> step(level, index, dx, dy) }

    @Test
    fun overlappingReportsKeepBothMoves() {
        val vm = UnblockJamViewModel(app)
        vm.loadLevel(0, 15)
        val start = assertNotNull(vm.uiState.value.currentLevelData)

        val byIndex = start.blocks.indices.mapNotNull { i -> legalStep(start, i)?.let { i to it } }
        assertTrue(byIndex.size >= 2, "level 15 should open with two movable blocks: $byIndex")
        val (firstIndex, first) = byIndex[0]
        val second =
            byIndex.drop(1).firstNotNullOfOrNull { (j, stepped) ->
                // The intervening move as the second drag reports it: built on the start board,
                // and still legal once the first move is on the board.
                val reported = stepped.level.blocks[j]
                val clashes =
                    first.level.blocks.indices.any { k ->
                        k != j &&
                            reported.position != first.level.blocks[j].position &&
                            overlaps(reported, first.level.blocks[k])
                    }
                if (clashes) null else stepped
            }
        assertNotNull(second, "need a second move that still fits after the first")

        vm.onBlockMoved(first.level)
        vm.onBlockMoved(second.level)

        val secondIndex = second.level.lastMovedBlockIndex!!
        val expected =
            first.level.blocks.toMutableList().also {
                it[secondIndex] = it[secondIndex].copy(position = second.level.blocks[secondIndex].position)
            }
        assertEquals(
            expected,
            vm.uiState.value.currentLevelData!!
                .blocks,
        )
        assertEquals(2, vm.uiState.value.history.size)
        assertEquals(2, vm.getCurrentMoves())

        vm.onUndo()
        assertEquals(
            first.level.blocks,
            vm.uiState.value.currentLevelData!!
                .blocks,
        )
        vm.onUndo()
        assertEquals(
            start.blocks,
            vm.uiState.value.currentLevelData!!
                .blocks,
        )
    }

    /**
     * A shipped level where two blocks can each step from the start, but the second step's
     * destination is a cell the first step has meanwhile moved into, as
     * (level index, first step, second step); null when no level stages the clash.
     */
    private fun findStaleClash(): Triple<Int, StepResult.Moved, StepResult.Moved>? {
        for ((levelIndex, level) in LevelPack.packs[0].levels.withIndex()) {
            for (i in level.blocks.indices) {
                for (j in level.blocks.indices) {
                    staleClashAt(level, levelIndex, i, j)?.let { return it }
                }
            }
        }
        return null
    }

    /** The clash staged by blocks [i] then [j] of [level], or null when they do not clash. */
    private fun staleClashAt(
        level: LevelData,
        levelIndex: Int,
        i: Int,
        j: Int,
    ): Triple<Int, StepResult.Moved, StepResult.Moved>? {
        if (i == j) return null
        val firstStep = legalStep(level, i) ?: return null
        val secondStep = legalStep(level, j) ?: return null
        val reported = secondStep.level.blocks[j]
        val taken =
            reported.position != firstStep.level.blocks[j].position &&
                firstStep.level.blocks.indices.any { k ->
                    k != j && overlaps(reported, firstStep.level.blocks[k])
                }
        return if (taken) Triple(levelIndex, firstStep, secondStep) else null
    }

    /** A staged swept-path clash: the intervening step, and the stale multi-cell report. */
    private data class SweptClash(
        val levelIndex: Int,
        val first: StepResult.Moved,
        val reported: LevelData,
    )

    /**
     * A shipped level where one block can slide at least two cells from the start, and
     * another block can step into a cell that slide sweeps through (but not into its
     * destination); null when no level stages it.
     */
    private fun findSweptClash(): SweptClash? =
        LevelPack.packs[0].levels.withIndex().firstNotNullOfOrNull { (levelIndex, level) ->
            level.blocks.indices.firstNotNullOfOrNull { blockIndex ->
                sweptClashForBlock(level, levelIndex, blockIndex)
            }
        }

    private fun sweptClashForBlock(
        level: LevelData,
        levelIndex: Int,
        blockIndex: Int,
    ): SweptClash? {
        val block = level.blocks[blockIndex]
        val nonSquare = block.dimension.width != block.dimension.height
        if (block.fixed || !nonSquare) return null
        val horizontal = block.dimension.width > block.dimension.height
        return listOf(-3, -2, 2, 3).firstNotNullOfOrNull { dist ->
            sweptClashAtDistance(level, levelIndex, blockIndex, horizontal, dist)
        }
    }

    private fun sweptClashAtDistance(
        level: LevelData,
        levelIndex: Int,
        blockIndex: Int,
        horizontal: Boolean,
        dist: Int,
    ): SweptClash? {
        val block = level.blocks[blockIndex]
        val destination = shiftedBlock(block, horizontal, dist)
        if (!isMoveValid(destination, level.blocks - block, level.dimension)) return null
        val swept =
            (1 until kotlin.math.abs(dist)).map { stepIndex ->
                shiftedBlock(block, horizontal, if (dist > 0) stepIndex else -stepIndex)
            }
        val intervening =
            findInterveningStep(level, blockIndex, swept, destination) ?: return null
        val reportedBlocks = level.blocks.toMutableList().also { it[blockIndex] = destination }
        return SweptClash(
            levelIndex,
            intervening,
            level.copy(blocks = reportedBlocks, lastMovedBlockIndex = blockIndex),
        )
    }

    private fun shiftedBlock(
        block: Block,
        horizontal: Boolean,
        offset: Int,
    ): Block =
        block.copy(
            position =
                Coord(
                    block.position.x + if (horizontal) offset else 0,
                    block.position.y + if (horizontal) 0 else offset,
                ),
        )

    private fun findInterveningStep(
        level: LevelData,
        excludedIndex: Int,
        swept: List<Block>,
        destination: Block,
    ): StepResult.Moved? =
        level.blocks.indices
            .filter { it != excludedIndex }
            .firstNotNullOfOrNull { otherIndex ->
                directions.firstNotNullOfOrNull { (dx, dy) ->
                    val stepped = step(level, otherIndex, dx, dy)
                    val movedBlock = stepped?.level?.blocks?.get(otherIndex)
                    val blocksPath =
                        movedBlock != null &&
                            swept.any { overlaps(movedBlock, it) } &&
                            !overlaps(movedBlock, destination)
                    if (blocksPath) stepped else null
                }
            }

    @Test
    fun staleReportThroughACellTakenInTheMeantimeIsRefused() {
        val clash = assertNotNull(findSweptClash(), "no shipped level stages the swept clash")

        val vm = UnblockJamViewModel(app)
        vm.loadLevel(0, clash.levelIndex)
        vm.onBlockMoved(clash.first.level)
        val before = vm.uiState.value
        assertEquals(1, vm.getCurrentMoves())

        vm.onBlockMoved(clash.reported)
        assertEquals(
            before,
            vm.uiState.value,
            "a stale slide whose path a committed move has since blocked must be " +
                "refused, not teleported through the intervening block",
        )
        assertEquals(1, vm.getCurrentMoves())
    }

    @Test
    fun staleReportIntoACellTakenInTheMeantimeIsRefused() {
        val (levelIndex, first, second) =
            assertNotNull(findStaleClash(), "no shipped level stages the clash")

        val vm = UnblockJamViewModel(app)
        vm.loadLevel(0, levelIndex)
        vm.onBlockMoved(first.level)
        val before = vm.uiState.value
        assertEquals(1, vm.getCurrentMoves())

        vm.onBlockMoved(second.level)
        assertEquals(before, vm.uiState.value, "the stale move must not disturb the board")
        assertEquals(1, vm.getCurrentMoves())
    }
}
