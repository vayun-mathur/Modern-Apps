package com.vayunmathur.games.chess

import android.content.Intent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.games.chess.data.Board
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.data.PieceType
import com.vayunmathur.games.chess.data.Position
import com.vayunmathur.games.chess.intents.LichessOAuthRedirect
import com.vayunmathur.games.chess.platform.OnlineAuth
import com.vayunmathur.games.chess.platform.OnlineChessUiState
import com.vayunmathur.games.chess.platform.OnlineConnection
import com.vayunmathur.games.chess.util.ChessActions
import com.vayunmathur.games.chess.util.ChessUiState
import com.vayunmathur.games.chess.util.PuzzleActions
import com.vayunmathur.games.chess.util.PuzzleStatus
import com.vayunmathur.games.chess.util.PuzzleUiState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class DeepAuditHardeningTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `oauth redirect contract validates scheme host path action and bounds`() {
        val valid =
            LichessOAuthRedirect.from(
                Intent(Intent.ACTION_VIEW).setData("modernapps://lichess-callback?code=c1&state=s1".toUri()),
            )
        assertEquals(LichessOAuthRedirect.Success("c1", "s1"), valid)

        val errorUri = "modernapps://lichess-callback?error=access_denied&state=s1".toUri()
        val err = LichessOAuthRedirect.from(Intent(Intent.ACTION_VIEW).setData(errorUri))
        assertEquals(LichessOAuthRedirect.Error("access_denied", "s1"), err)

        // Blank, malformed path/port/action, or oversized params must be rejected.
        assertNull(
            LichessOAuthRedirect.from(
                Intent(Intent.ACTION_VIEW).setData("modernapps://lichess-callback?code=&state=s1".toUri()),
            ),
        )
        assertNull(
            LichessOAuthRedirect.from(
                Intent(Intent.ACTION_VIEW).setData("modernapps://lichess-callback/extra?code=c1&state=s1".toUri()),
            ),
        )
        assertNull(
            LichessOAuthRedirect.from(
                Intent(Intent.ACTION_VIEW).setData("modernapps://lichess-callback:8080?code=c1&state=s1".toUri()),
            ),
        )
        assertNull(
            LichessOAuthRedirect.from(
                Intent(Intent.ACTION_SEND).setData("modernapps://lichess-callback?code=c1&state=s1".toUri()),
            ),
        )
        val huge = "a".repeat(600)
        assertNull(
            LichessOAuthRedirect.from(
                Intent(Intent.ACTION_VIEW).setData("modernapps://lichess-callback?code=$huge&state=s1".toUri()),
            ),
        )
    }

    @Test
    fun `promotePawn on empty or out of bounds square returns board without throwing`() {
        val board = Board.initialState
        assertEquals(board, board.promotePawn(Position(4, 4), PieceType.QUEEN))
        assertEquals(board, board.promotePawn(Position(-1, 9), PieceType.QUEEN))
    }

    @Test
    fun `game status announces check and checkmate via live region`() {
        rule.setContent {
            ChessGameScreen(
                state = ChessUiState(gameStatus = "Check!"),
                actions = ChessActions.Noop,
                onNewGame = {},
                onOpenGameCenter = {},
            )
        }
        val live =
            rule
                .onNodeWithText("Check!")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.LiveRegion)
        assertEquals(LiveRegionMode.Polite, live)
    }

    @Test
    fun `puzzle status uses live region and rating is a heading`() {
        rule.setContent {
            PuzzleBoardScreen(
                state = PuzzleUiState(rating = 1500, status = PuzzleStatus.Solved),
                actions = PuzzleActions.Noop,
            )
        }
        val statusNode = rule.onNodeWithText("Solved!").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, statusNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val ratingNode = rule.onNodeWithText("Rating 1500").fetchSemanticsNode()
        assertNotNull(ratingNode.config.getOrNull(SemanticsProperties.Heading))
    }

    @Test
    fun `online result uses live region`() {
        val playing =
            OnlineConnection.Playing(
                gameId = "g1",
                localColor = PieceColor.WHITE,
                resultText = "You win!",
            )
        rule.setContent {
            ChessOnlineScreen(OnlineChessUiState(auth = OnlineAuth.SignedIn("ada"), connection = playing))
        }
        val node = rule.onNodeWithText("You win!").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test
    fun `level stepper meets 48dp minimum touch target and describes stars`() {
        rule.setContent {
            LevelStepper(count = 3, current = 0, stars = listOf(0, 3, 0), onSelect = {})
        }
        val levelTwo = rule.onNodeWithContentDescription("Level 2, 3 stars")
        levelTwo.assertWidthIsAtLeast(48.dp)
        levelTwo.assertHeightIsAtLeast(48.dp)
    }
}
