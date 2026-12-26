package com.vayunmathur.games.chess.ui

import android.content.Intent
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.games.chess.MainActivity
import com.vayunmathur.games.chess.data.Board
import com.vayunmathur.games.chess.data.PieceColor
import com.vayunmathur.games.chess.data.Position
import com.vayunmathur.games.chess.network.LichessTimeControl
import com.vayunmathur.games.chess.network.UciMove
import com.vayunmathur.games.chess.platform.OnlineAuth
import com.vayunmathur.games.chess.platform.OnlineChessUiState
import com.vayunmathur.games.chess.platform.OnlineChessViewModel
import com.vayunmathur.games.chess.platform.OnlineConnection
import com.vayunmathur.library.util.ConnectivityMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive offline-safe E2E tests for Online Play (`Route.Online` + `Route.OnlineGame`):
 * - Signed-out state and `OfflineAware` banner / CTA enabledness matching live connectivity
 * - OAuth callback deep-link intents (denied / non-matching) handled cleanly without crashing
 * - Signed-in lobby controls (time controls, Quick Seek / Seeking + Cancel, Challenge input
 *   validation, Sign out) driven deterministically with zero outbound network traffic
 * - Live `Route.OnlineGame`: clocks, Abort dialog (Cancel), Resign dialog (Cancel), Pawn
 *   Promotion dialog (Cancel), Reconnecting banner, Abort hiding after move 1, and terminal
 *   result + Back to lobby navigation
 */
@RunWith(AndroidJUnit4::class)
class OnlineE2eTest {
    @Test
    fun onlineTab_signedOut_respectsConnectivityAndOfflineBanner() {
        val session = ChessE2eHarness.launch()
        session.tapText(ChessTestSession.ONLINE_TAB_LABEL)

        session.waitText(ChessTestSession.ONLINE_TAB_LABEL)
        val signInButton = session.waitText("Sign in with Lichess")

        // Signed-in lobby controls must stay hidden while signed out.
        assertNull(session.device.findObject(By.text("Quick Seek")))
        assertNull(session.device.findObject(By.text("Challenge")))
        assertNull(session.device.findObject(By.text("Sign out")))

        val online = ConnectivityMonitor.isOnline(session.targetContext)
        if (!online) {
            session.waitText("No internet connection")
            assertFalse(
                "Sign in button must be disabled when offline",
                session.isControlEnabled(signInButton),
            )
        } else {
            assertNull(session.device.findObject(By.text("No internet connection")))
            assertTrue(
                "Sign in button should be enabled when online",
                session.isControlEnabled(signInButton),
            )
        }
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun oauthRedirectIntents_deniedAndUnknown_staySignedOutWithoutCrash() {
        val session = ChessE2eHarness.launch()
        session.tapText(ChessTestSession.ONLINE_TAB_LABEL)
        session.waitText("Sign in with Lichess")

        val denied =
            Intent(session.targetContext, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = "modernapps://lichess-callback?error=access_denied&state=e2e".toUri()
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        session.targetContext.startActivity(denied)

        val unrelated =
            Intent(session.targetContext, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = "https://example.com/not-chess".toUri()
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        session.targetContext.startActivity(unrelated)

        session.waitText("Sign in with Lichess")
        assertNull(session.device.findObject(By.text("Sign out")))
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun signedInLobby_controlsSeekingCancelAndSignOut_offlineSafe() {
        val session = ChessE2eHarness.launch()
        session.tapText(ChessTestSession.ONLINE_TAB_LABEL)
        session.waitText("Sign in with Lichess")

        val vm = onlineViewModel(session)
        // Drive signed-in lobby state directly (no token-store write -> zero network streams).
        vm.uiStateFlow.value = OnlineChessUiState(auth = OnlineAuth.SignedIn("e2e_player"))

        session.waitText("Signed in as e2e_player")
        session.waitText("Sign out")
        session.waitText("1+0")
        session.waitText("3+2")
        session.waitText("5+3")
        session.waitText("10+0")
        session.waitText("Quick Seek")
        session.waitText("Challenge by username")
        val challengeBtn = session.waitText("Challenge")
        assertFalse(
            "Challenge must be disabled when username is blank",
            session.isControlEnabled(challengeBtn),
        )

        // Seeking state renders time control + Cancel; Cancel returns to Quick Seek locally.
        vm.uiStateFlow.value =
            OnlineChessUiState(
                auth = OnlineAuth.SignedIn("e2e_player"),
                connection = OnlineConnection.Seeking(LichessTimeControl.BLITZ_3_2),
            )
        session.waitText("Seeking 3+2…")
        session.tapText("Cancel")
        session.waitText("Quick Seek")

        // Sign out returns to signed-out CTA.
        session.tapText("Sign out")
        session.waitText("Sign in with Lichess")
        assertNull(session.device.findObject(By.text("Quick Seek")))
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    @Test
    fun liveOnlineGame_abortResignPromotionDialogsCancel_andBackToLobby() {
        val session = ChessE2eHarness.launch()
        session.tapText(ChessTestSession.ONLINE_TAB_LABEL)
        session.waitText("Sign in with Lichess")

        val vm = onlineViewModel(session)
        val initialPlaying =
            OnlineConnection.Playing(
                gameId = "e2e001",
                localColor = PieceColor.WHITE,
                opponentName = "e2e_rival",
                board = Board.initialState,
                turn = PieceColor.WHITE,
                whiteClockMs = 300_000L,
                blackClockMs = 300_000L,
            )
        vm.uiStateFlow.value =
            OnlineChessUiState(
                auth = OnlineAuth.SignedIn("e2e_player"),
                connection = initialPlaying,
            )

        // OnlineGameRouteEffect pushes Route.OnlineGame with opponent title, clocks, and Abort/Resign.
        session.waitText("e2e_rival")
        session.waitText("White 5:00")
        session.waitText("Black 5:00")
        session.waitDesc("e2, White Pawn")
        session.waitText("Abort")
        session.waitText("Resign")

        // Abort confirmation dialog: Cancel dismisses without leaving the game.
        session.tapText("Abort")
        session.waitText("Abort this game?")
        session.clickDialogButton("Abort this game?", "Cancel")
        session.waitGone(By.text("Abort this game?"))
        session.waitText("e2e_rival")

        // Resign confirmation dialog: Cancel dismisses without leaving the game.
        session.tapText("Resign")
        session.waitText("Resign this game?")
        session.clickDialogButton("Resign this game?", "Cancel")
        session.waitGone(By.text("Resign this game?"))
        session.waitText("e2e_rival")

        // Pending pawn promotion dialog: Cancel clears pendingPromotion locally.
        vm.uiStateFlow.value =
            vm.uiStateFlow.value.copy(
                connection = initialPlaying.copy(pendingPromotion = UciMove(Position(1, 0), Position(0, 0))),
            )
        session.waitText("Promote Pawn")
        session.clickDialogButton("Promote Pawn", "Cancel")
        session.waitGone(By.text("Promote Pawn"))
        assertNull((vm.uiState.value.connection as OnlineConnection.Playing).pendingPromotion)

        // After move 1 (e2 -> e4) + reconnecting banner: Abort hides while Resign remains.
        val afterMove = Board.initialState.movePiece(Position(6, 4), Position(4, 4))
        vm.uiStateFlow.value =
            vm.uiStateFlow.value.copy(
                connection = initialPlaying.copy(board = afterMove, turn = PieceColor.BLACK, reconnecting = true),
            )
        session.waitText("Reconnecting…")
        session.waitText("e4")
        session.waitGone(By.text("Abort"))
        session.waitText("Resign")

        // Terminal result shows Back to lobby; tapping it pops Route.OnlineGame back to lobby.
        vm.uiStateFlow.value =
            vm.uiStateFlow.value.copy(
                connection =
                    initialPlaying.copy(
                        board = afterMove,
                        turn = PieceColor.BLACK,
                        reconnecting = false,
                        resultText = "You resigned.",
                    ),
            )
        session.waitText("You resigned.")
        session.waitGone(By.text("Resign"))
        session.tapText("Back to lobby")
        session.waitText("Signed in as e2e_player")
        assertEquals(session.packageName, session.device.currentPackageName)
    }

    private fun onlineViewModel(session: ChessTestSession): OnlineChessViewModel {
        val activity = session.resumedMainActivity()
        var vm: OnlineChessViewModel? = null
        session.instrumentation.runOnMainSync {
            vm = ViewModelProvider(activity)[OnlineChessViewModel::class.java]
        }
        return vm!!
    }
}
