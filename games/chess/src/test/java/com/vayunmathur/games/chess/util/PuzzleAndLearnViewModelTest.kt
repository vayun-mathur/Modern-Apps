package com.vayunmathur.games.chess.util

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.chess.data.Board
import com.vayunmathur.games.chess.data.LearnRepository
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.data.PieceType
import com.vayunmathur.games.chess.data.Position
import com.vayunmathur.games.chess.data.Puzzle
import com.vayunmathur.games.chess.data.PuzzleMove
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PuzzleAndLearnViewModelTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest fun setUp() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun tearDown() { Dispatchers.resetMain() }

    private fun await(desc: String, timeoutMs: Long = 15_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(50)
        }
        assertTrue(cond(), "timed out waiting for $desc")
    }

    @Test fun `puzzle loads, wrong clicks fail or deselect, solution replay solves`() {
        val vm = PuzzleViewModel(app)
        assertEquals(PuzzleStatus.Loading, vm.uiState.value.status)
        vm.onSquareClick(Position(0, 0)) // no puzzle yet
        vm.showSolution(); vm.onPromote(PieceType.QUEEN) // no-ops without a puzzle
        vm.loadRandom(PuzzleDifficulty.EASY)
        await("puzzle solving") { vm.uiState.value.status == PuzzleStatus.Solving && vm.uiState.value.puzzle != null }
        val state = vm.uiState.value
        val puzzle = assertNotNull(state.puzzle)
        assertTrue(puzzle.rating in PuzzleDifficulty.EASY.range)
        assertEquals(1, state.solutionIndex)
        vm.showSolution()
        await("solution solved") { vm.uiState.value.status == PuzzleStatus.Solved }
        assertEquals(puzzle.solution.size, vm.uiState.value.solutionIndex)
    }

    @Test fun `playing the solution solves and a wrong legal move allows direct retry`() {
        val vm = PuzzleViewModel(app)
        vm.loadRandom(PuzzleDifficulty.EASY)
        await("solving") { vm.uiState.value.status == PuzzleStatus.Solving }
        // Play every remaining solution move correctly
        var guard = 0
        while (vm.uiState.value.status == PuzzleStatus.Solving && guard++ < 12) {
            val st = vm.uiState.value
            val expected = st.puzzle!!.solution[st.solutionIndex]
            vm.onSquareClick(expected.from)
            vm.onSquareClick(expected.to)
            if (vm.uiState.value.board.promotionPosition != null && expected.promotion != null) {
                vm.onPromote(expected.promotion!!)
            }
            await("advance") {
                vm.uiState.value.status != PuzzleStatus.Solving ||
                    vm.uiState.value.solutionIndex != st.solutionIndex
            }
            // Opponent reply is delayed; wait until it lands (index moves again or solved)
            Thread.sleep(600)
        }
        await("solved") { vm.uiState.value.status == PuzzleStatus.Solved }

        // Deterministic puzzle: fail once, fail a second time, then solve directly by moving again.
        fun sq(file: Char, rank: Int) = Position(8 - rank, file - 'a')
        val scholarsMate = Puzzle(
            rating = 812,
            board = Board.fromFen("rnbqk1nr/pppp1ppp/8/2b1p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 0 3"),
            solution = listOf(
                PuzzleMove(sq('g', 8), sq('f', 6), null),
                PuzzleMove(sq('h', 5), sq('f', 7), null),
            ),
        )
        vm.loadPuzzle(scholarsMate)
        await("scholars mate ready") { vm.uiState.value.status == PuzzleStatus.Solving }
        val preWrongBoard = vm.uiState.value.board

        // First wrong move -> Failed, board stays at pre-wrong-move position.
        vm.onSquareClick(sq('h', 5))
        vm.onSquareClick(sq('e', 5))
        assertEquals(PuzzleStatus.Failed, vm.uiState.value.status)
        assertEquals(preWrongBoard, vm.uiState.value.board)
        assertEquals(1, vm.uiState.value.solutionIndex)
        assertNull(vm.uiState.value.selectedPiece)

        // Second wrong move directly from Failed -> stays Failed, board still intact.
        vm.onSquareClick(sq('d', 2))
        assertEquals(sq('d', 2), vm.uiState.value.selectedPiece)
        vm.onSquareClick(sq('d', 3))
        assertEquals(PuzzleStatus.Failed, vm.uiState.value.status)
        assertEquals(preWrongBoard, vm.uiState.value.board)
        assertEquals(1, vm.uiState.value.solutionIndex)
        assertNull(vm.uiState.value.selectedPiece)

        // Correct move directly from Failed -> solves cleanly.
        vm.onSquareClick(sq('h', 5))
        vm.onSquareClick(sq('f', 7))
        assertEquals(PuzzleStatus.Solved, vm.uiState.value.status)
        assertEquals(2, vm.uiState.value.solutionIndex)
    }

    @Test fun `direct retry from failed works via drag, mid-line, showSolution, and wrong promotion`() {
        fun sq(file: Char, rank: Int) = Position(8 - rank, file - 'a')
        val vm = PuzzleViewModel(app)

        // Multi-move puzzle: play move 1 right, fail on move 2, retry by drag without resetting move 1.
        val foolsMate = Puzzle(
            rating = 900,
            board = Board.initialState,
            solution = listOf(
                PuzzleMove(sq('f', 2), sq('f', 3), null),
                PuzzleMove(sq('e', 7), sq('e', 5), null),
                PuzzleMove(sq('g', 2), sq('g', 4), null),
                PuzzleMove(sq('d', 8), sq('h', 4), null),
            ),
        )
        vm.loadPuzzle(foolsMate)
        await("fools mate ready") { vm.uiState.value.status == PuzzleStatus.Solving }
        vm.onSquareDrop(sq('e', 7), sq('e', 5))
        await("opponent reply landed") {
            vm.uiState.value.status == PuzzleStatus.Solving && vm.uiState.value.solutionIndex == 3
        }
        val move2Board = vm.uiState.value.board

        // Wrong move at solutionIndex 3 via drag -> Failed, stays at index 3.
        vm.onSquareDrop(sq('d', 7), sq('d', 6))
        assertEquals(PuzzleStatus.Failed, vm.uiState.value.status)
        assertEquals(3, vm.uiState.value.solutionIndex)
        assertEquals(move2Board, vm.uiState.value.board)

        // Correct move at solutionIndex 3 directly via drag -> Solved.
        vm.onSquareDrop(sq('d', 8), sq('h', 4))
        assertEquals(PuzzleStatus.Solved, vm.uiState.value.status)
        assertEquals(4, vm.uiState.value.solutionIndex)

        // Show solution still works from Failed state.
        vm.loadPuzzle(foolsMate)
        await("fools mate reloaded") { vm.uiState.value.status == PuzzleStatus.Solving }
        vm.onSquareClick(sq('d', 7))
        vm.onSquareClick(sq('d', 6))
        assertEquals(PuzzleStatus.Failed, vm.uiState.value.status)
        vm.showSolution()
        await("solution replayed from failed") { vm.uiState.value.status == PuzzleStatus.Solved }
        assertEquals(4, vm.uiState.value.solutionIndex)

        // Wrong promotion piece restores the pawn to the 7th rank so the player can retry directly.
        val promoPuzzle = Puzzle(
            rating = 1100,
            board = Board.fromFen("4k3/P7/8/8/8/8/8/4K3 b - - 0 1"),
            solution = listOf(
                PuzzleMove(sq('e', 8), sq('d', 7), null),
                PuzzleMove(sq('a', 7), sq('a', 8), PieceType.QUEEN),
            ),
        )
        vm.loadPuzzle(promoPuzzle)
        await("promo puzzle ready") { vm.uiState.value.status == PuzzleStatus.Solving }
        val prePromoBoard = vm.uiState.value.board

        vm.onSquareClick(sq('a', 7))
        vm.onSquareClick(sq('a', 8))
        assertEquals(sq('a', 8), vm.uiState.value.board.promotionPosition)

        // Pick wrong promotion piece -> Failed, pawn restored to a7, dialog closed.
        vm.onPromote(PieceType.KNIGHT)
        assertEquals(PuzzleStatus.Failed, vm.uiState.value.status)
        assertNull(vm.uiState.value.board.promotionPosition)
        assertEquals(prePromoBoard, vm.uiState.value.board)
        assertEquals(PieceType.PAWN, vm.uiState.value.board.pieces[1][0]?.type)
        assertEquals(PieceColor.WHITE, vm.uiState.value.board.pieces[1][0]?.color)
        assertNull(vm.uiState.value.board.pieces[0][0])

        // Retry directly from Failed with the correct promotion piece -> Solved.
        vm.onSquareClick(sq('a', 7))
        vm.onSquareClick(sq('a', 8))
        assertEquals(sq('a', 8), vm.uiState.value.board.promotionPosition)
        vm.onPromote(PieceType.QUEEN)
        assertEquals(PuzzleStatus.Solved, vm.uiState.value.status)
        assertEquals(PieceType.QUEEN, vm.uiState.value.board.pieces[0][0]?.type)
    }

    @Test fun `puzzle difficulty bands map to rating ranges`() {
        assertTrue(PuzzleDifficulty.EASY.range.first < PuzzleDifficulty.MEDIUM.range.first)
        assertTrue(PuzzleDifficulty.MEDIUM.range.first < PuzzleDifficulty.HARD.range.first)
        assertEquals(400, PuzzleDifficulty.EASY.range.first)
    }

    @Test fun `learn loads first stage and navigates levels`() {
        LearnRepository.ensureLoaded(ctx)
        val cat = LearnRepository.categories.first()
        val stage = cat.stages.first()
        val vm = LearnViewModel(app)
        assertNull(vm.uiState.value.stage)
        vm.retryLevel(); vm.nextLevel(); vm.goToLevel(0) // no-ops before load
        vm.loadStage(cat.key, stage.key)
        await("learn stage") { vm.uiState.value.stage?.key == stage.key && vm.uiState.value.level != null }
        assertEquals(0, vm.uiState.value.levelIndex)
        if (stage.levels.size > 1) {
            vm.goToLevel(1)
            assertEquals(1, vm.uiState.value.levelIndex)
            vm.goToLevel(999) // out of range: ignored
            assertEquals(1, vm.uiState.value.levelIndex)
            vm.retryLevel()
            assertEquals(1, vm.uiState.value.levelIndex)
        }
        vm.loadStage("no-such-cat", "no-such-stage")
        // Failed load leaves current stage in place (launch returns early)
        assertEquals(stage.key, vm.uiState.value.stage?.key)
    }

    @Test fun `learn cancelling a promotion puts the pawn back uncounted`() {
        val vm = LearnViewModel(app)
        vm.loadStage("chessPieces", "pawn")
        await("pawn stage") { vm.uiState.value.level != null }
        vm.goToLevel(0) // a lone pawn on a5
        await("level 0") { vm.uiState.value.levelIndex == 0 && vm.uiState.value.level != null }
        fun sq(file: Char, rank: Int) = com.vayunmathur.games.chess.data.Position(8 - rank, file - 'a')
        // Learn keeps the moved piece selected, so only tap the piece when it isn't already.
        fun move(from: com.vayunmathur.games.chess.data.Position, to: com.vayunmathur.games.chess.data.Position) {
            if (vm.uiState.value.selectedPiece != from) vm.onSquareClick(from)
            vm.onSquareClick(to)
        }
        move(sq('a', 5), sq('a', 6))
        move(sq('a', 6), sq('a', 7))
        val before = vm.uiState.value
        move(sq('a', 7), sq('a', 8))
        assertNotNull(vm.uiState.value.board.promotionPosition, "picker is up")
        vm.onCancelPromotion()
        assertNull(vm.uiState.value.board.promotionPosition)
        assertEquals(before.board, vm.uiState.value.board, "pawn back on a7")
        assertEquals(before.nbMoves, vm.uiState.value.nbMoves, "the cancelled step is not counted")
        assertEquals(LearnStatus.Playing, vm.uiState.value.status)
    }
}
