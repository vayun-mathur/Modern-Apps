package com.vayunmathur.games.arrows.domain

import com.vayunmathur.games.arrows.data.ArrowPiece
import com.vayunmathur.games.arrows.data.ArrowsPuzzle
import com.vayunmathur.games.arrows.data.DAILY_ARROWS
import com.vayunmathur.games.arrows.data.DAILY_BOARD
import com.vayunmathur.games.arrows.data.DAILY_MIRRORS
import com.vayunmathur.games.arrows.data.Direction
import com.vayunmathur.games.arrows.data.MIRROR_FIRST_LEVEL
import com.vayunmathur.games.arrows.data.Mirror
import com.vayunmathur.games.arrows.data.arrowCountForLevel
import com.vayunmathur.games.arrows.data.boardSizeForLevel
import com.vayunmathur.games.arrows.data.mirrorCountForLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Mirror necessity, as opposed to mirror use: a mirror can lie on an arrow's route and still be
 * decoration, because that arrow may also have a straight way out. These tests pin the mechanical
 * definition — clearable with mirrors, unclearable with every mirror removed, both judged by
 * [ArrowsRules.solve] — on handcrafted boards, and then on generated boards per tier.
 */
class ArrowsMirrorNecessityTest {
    private val cols = 5
    private val rows = 5

    private fun at(
        row: Int,
        col: Int,
    ) = row * cols + col

    /** An arrow that bends up through a `/` mirror, but could equally fly straight off the board. */
    private fun decorativeBoard(): ArrowsPuzzle {
        val piece = ArrowPiece(0, listOf(at(2, 1), at(2, 2)), Direction.RIGHT)
        return ArrowsPuzzle(cols, rows, listOf(piece), mapOf(at(2, 3) to Mirror.FORWARD))
    }

    /**
     * Two arrows facing each other across a `/` mirror. Straight, each runs into the other and
     * neither can ever leave; through the mirror the left one turns up and the right one down.
     */
    private fun loadBearingBoard(): ArrowsPuzzle {
        val left = ArrowPiece(0, listOf(at(2, 0), at(2, 1)), Direction.RIGHT)
        val right = ArrowPiece(1, listOf(at(2, 4), at(2, 3)), Direction.LEFT)
        return ArrowsPuzzle(cols, rows, listOf(left, right), mapOf(at(2, 2) to Mirror.FORWARD))
    }

    @Test
    fun aUsedMirrorCanStillBeDecoration() {
        val puzzle = decorativeBoard()
        val metrics = ArrowsAnalysis.metrics(puzzle)
        // The mirror is genuinely used: the arrow's route runs through it.
        assertEquals(1, metrics.mirrorUseCount)
        assertNotNull(ArrowsRules.solve(puzzle))
        // But the board also clears with the mirror removed, so it is not required.
        assertNotNull(ArrowsRules.solve(ArrowsAnalysis.withoutMirrors(puzzle)))
        assertFalse(ArrowsAnalysis.requiresMirrors(puzzle))
        assertEquals(0, metrics.requiredMirrorCount)
        assertFalse(metrics.requiresMirrors)
    }

    @Test
    fun aMirrorThatBreaksAStandoffIsLoadBearing() {
        val puzzle = loadBearingBoard()
        assertNotNull(ArrowsRules.solve(puzzle), "the bounce should clear the standoff")
        assertNull(
            ArrowsRules.solve(ArrowsAnalysis.withoutMirrors(puzzle)),
            "facing arrows with no bend can never leave",
        )
        assertTrue(ArrowsAnalysis.requiresMirrors(puzzle))
        val metrics = ArrowsAnalysis.metrics(puzzle)
        assertTrue(metrics.requiresMirrors)
        assertEquals(1, metrics.requiredMirrorCount, "the only mirror is the load-bearing one")
    }

    @Test
    fun aBoardWithNoMirrorsDoesNotRequireMirrors() {
        val puzzle =
            ArrowsPuzzle(
                cols,
                rows,
                listOf(ArrowPiece(0, listOf(at(2, 1), at(2, 2)), Direction.RIGHT)),
            )
        assertNotNull(ArrowsRules.solve(puzzle))
        assertFalse(ArrowsAnalysis.requiresMirrors(puzzle))
        assertEquals(0, ArrowsAnalysis.requiredMirrorCount(puzzle))
    }

    @Test
    fun anUnclearableBoardDoesNotCountAsRequiringMirrors() {
        // Necessity is "clearable with, unclearable without" — an impossible board proves nothing.
        val left = ArrowPiece(0, listOf(at(2, 0), at(2, 1)), Direction.RIGHT)
        val right = ArrowPiece(1, listOf(at(2, 4), at(2, 3)), Direction.LEFT)
        val puzzle = ArrowsPuzzle(cols, rows, listOf(left, right))
        assertNull(ArrowsRules.solve(puzzle))
        assertFalse(ArrowsAnalysis.requiresMirrors(puzzle))
    }

    @Test
    fun everyGeneratedMirrorBoardPerTierRequiresItsMirrors() {
        for (difficulty in ArrowsDifficulty.entries) {
            var mirrorBoards = 0
            for (seed in 0 until 6) {
                val puzzle =
                    assertNotNull(
                        ArrowsGenerator.generateSeeded(
                            cols = 7,
                            rows = 9,
                            targetPieces = 14,
                            mirrorCount = 2,
                            seed = 41_000L + seed * 733L,
                            difficulty = difficulty,
                        ),
                        "$difficulty seed $seed produced nothing",
                    )
                assertNotNull(ArrowsRules.solve(puzzle), "$difficulty seed $seed with mirrors")
                if (puzzle.mirrors.isEmpty()) continue
                mirrorBoards++
                assertTrue(
                    ArrowsAnalysis.requiresMirrors(puzzle),
                    "$difficulty seed $seed has mirrors the board does not need",
                )
                assertNull(
                    ArrowsRules.solve(ArrowsAnalysis.withoutMirrors(puzzle)),
                    "$difficulty seed $seed clears without its mirrors",
                )
            }
            assertTrue(mirrorBoards > 0, "$difficulty never emitted a mirror board")
        }
    }

    @Test
    fun mirrorlessGeneratedBoardsAreUnaffectedByTheGate() {
        val puzzle =
            assertNotNull(
                ArrowsGenerator.generateSeeded(
                    cols = 6,
                    rows = 8,
                    targetPieces = 12,
                    mirrorCount = 0,
                    seed = 4242L,
                    difficulty = ArrowsDifficulty.CASUAL,
                ),
            )
        assertTrue(puzzle.mirrors.isEmpty())
        assertNotNull(ArrowsRules.solve(puzzle))
        assertFalse(ArrowsAnalysis.requiresMirrors(puzzle))
    }

    @Test
    fun theFirstMirrorLevelsTeachAForcedBounce() {
        // Mirrors arrive at MIRROR_FIRST_LEVEL, which the level mapping puts in STANDARD (CASUAL is
        // the mirrorless run before it). The first mirror boards carry a single mirror, and the
        // gate makes that mirror the only way out — the bounce cannot be ignored while learning it.
        assertEquals(ArrowsDifficulty.CASUAL, ArrowsAnalysis.difficultyForLevel(MIRROR_FIRST_LEVEL - 1))
        assertEquals(ArrowsDifficulty.STANDARD, ArrowsAnalysis.difficultyForLevel(MIRROR_FIRST_LEVEL))
        for (level in MIRROR_FIRST_LEVEL until MIRROR_FIRST_LEVEL + 3) {
            val puzzle = assertNotNull(generateFor(level), "level $level produced nothing")
            assertEquals(1, puzzle.mirrors.size, "level $level should introduce one mirror at a time")
            assertTrue(ArrowsAnalysis.requiresMirrors(puzzle), "level $level mirror is decorative")
            assertEquals(
                1,
                ArrowsAnalysis.requiredMirrorCount(puzzle),
                "level $level's single mirror should be load-bearing",
            )
        }
    }

    @Test
    fun ladderMirrorBoardsRequireTheirMirrorsAndKeepTheirMirrors() {
        var mirrorBoards = 0
        var mirrors = 0
        var required = 0
        for (level in MIRROR_FIRST_LEVEL..60) {
            val puzzle = assertNotNull(generateFor(level), "level $level produced nothing")
            assertNotNull(ArrowsRules.solve(puzzle), "level $level with mirrors")
            // Conditional rule: no board is owed mirrors, but a board that has them must need them,
            // and a ladder level that asks for mirrors keeps at least one.
            assertTrue(puzzle.mirrors.isNotEmpty(), "level $level lost all its mirrors")
            mirrorBoards++
            mirrors += puzzle.mirrors.size
            required += ArrowsAnalysis.requiredMirrorCount(puzzle)
            assertTrue(
                ArrowsAnalysis.requiresMirrors(puzzle),
                "level $level (${puzzle.mirrors.size} mirrors) clears without them",
            )
            assertNull(ArrowsRules.solve(ArrowsAnalysis.withoutMirrors(puzzle)), "level $level")
        }
        assertTrue(mirrorBoards > 0)
        assertTrue(required > 0, "no individually load-bearing mirror in $mirrors mirrors")
    }

    @Test
    fun dailyMirrorBoardsRequireTheirMirrors() {
        val (dailyCols, dailyRows) = DAILY_BOARD
        for (day in 20_300L..20_307L) {
            val puzzle =
                assertNotNull(
                    ArrowsGenerator.generateSeeded(
                        dailyCols,
                        dailyRows,
                        DAILY_ARROWS,
                        DAILY_MIRRORS,
                        seed = 1_300_000_000L + day,
                    ),
                    "no daily board for day $day",
                )
            assertTrue(puzzle.mirrors.isNotEmpty(), "daily $day lost its mirrors")
            assertTrue(ArrowsAnalysis.requiresMirrors(puzzle), "daily $day clears without its mirrors")
        }
    }

    @Test
    fun necessityGatePreservesDeterminism() {
        val first = assertNotNull(generateFor(23))
        val second = assertNotNull(generateFor(23))
        assertEquals(first.pieces, second.pieces)
        assertEquals(first.mirrors, second.mirrors)
        assertTrue(ArrowsAnalysis.requiresMirrors(first))
    }

    /** Uses the same size, count, mirror, seed and tier rules the game uses for a real level. */
    private fun generateFor(level: Int) =
        boardSizeForLevel(level).let { (cols, rows) ->
            ArrowsGenerator.generateSeeded(
                cols = cols,
                rows = rows,
                targetPieces = arrowCountForLevel(level),
                mirrorCount = mirrorCountForLevel(level),
                seed = level.toLong(),
                difficulty = ArrowsAnalysis.difficultyForLevel(level),
            )
        }
}
