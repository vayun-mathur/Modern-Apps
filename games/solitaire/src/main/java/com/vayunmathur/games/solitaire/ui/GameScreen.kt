package com.vayunmathur.games.solitaire.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.vayunmathur.games.solitaire.Route
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.SolitaireProgressCodec
import com.vayunmathur.games.solitaire.platform.SolitaireViewModel
import com.vayunmathur.games.solitaire.platform.ensureMode
import com.vayunmathur.games.solitaire.platform.incrementTimer
import com.vayunmathur.games.solitaire.platform.saveInProgress
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.delay

@Composable
fun GameScreen(
    backStack: NavBackStack<Route>,
    viewModel: SolitaireViewModel,
    mode: GameMode,
) {
    val uiState by viewModel.uiState.collectAsState()
    LaunchedEffect(mode) { viewModel.ensureMode(mode) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.saveInProgress() }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val ticking =
        uiState.gameMode != null &&
            !SolitaireProgressCodec.isWon(uiState) &&
            lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(ticking) {
        while (ticking) {
            delay(1000)
            viewModel.incrementTimer()
        }
    }
    GameBoardScreen(state = uiState, mode = mode, actions = viewModel, onExit = { backStack.pop() })
}
