package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.Route
import com.vayunmathur.games.solitaire.data.GameConfig
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.platform.SolitaireViewModel
import com.vayunmathur.games.solitaire.ui.dialogs.GameConfigDialog
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.game.GameTopBarActions
import com.vayunmathur.library.ui.game.formatDuration
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.ui.R as UiR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(backStack: NavBackStack<Route>, viewModel: SolitaireViewModel) {
    var showGamePicker by remember { mutableStateOf(false) }
    var configMode by remember { mutableStateOf<GameMode?>(null) }
    val startGame = { mode: GameMode, config: GameConfig ->
        showGamePicker = false
        configMode = null
        if (viewModel.hasActiveGame()) viewModel.giveUp()
        viewModel.selectMode(mode, config)
        backStack.add(Route.Game(mode))
    }
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            GameTopBarActions(
                onOpenGameCenter = { backStack.add(Route.GameCenter) },
                onOpenSettings = { backStack.add(Route.Settings) },
            )
        },
    ) { paddingValues ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(paddingValues)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val uiState by viewModel.uiState.collectAsState()
                val activeMode = uiState.gameMode
                if (viewModel.hasActiveGame() && activeMode != null) {
                    Button(
                        onClick = { backStack.add(Route.Game(activeMode)) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(UiR.string.continue_label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Button(onClick = { showGamePicker = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(UiR.string.new_game),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                GameMode.entries.chunked(2).forEach { rowModes ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowModes.forEach { mode ->
                            val stats = viewModel.getStats(mode)
                            val modeName = mode.displayName()
                            Card(
                                Modifier.weight(1f),
                                colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerLow),
                            ) {
                                Column(
                                    Modifier
                                        .padding(12.dp)
                                        .fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        modeName,
                                        style = MaterialTheme.typography.titleSmall,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${stats.gamesWon}/${stats.gamesPlayed}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        stringResource(R.string.won),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (stats.bestTimeSeconds < Int.MAX_VALUE) {
                                        Text(
                                            formatDuration(stats.bestTimeSeconds),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showGamePicker) {
        AlertDialog(
            onDismissRequest = { showGamePicker = false },
            title = {
                Text(
                    stringResource(R.string.select_mode),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GameMode.entries.forEach { mode ->
                        Button(
                            onClick = {
                                if (mode == GameMode.FREECELL) {
                                    startGame(mode, GameConfig())
                                } else {
                                    showGamePicker = false
                                    configMode = mode
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                mode.displayName(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showGamePicker = false }) {
                    Text(stringResource(UiR.string.back))
                }
            },
        )
    }
    configMode?.let { mode ->
        GameConfigDialog(
            mode = mode,
            onStart = { config -> startGame(mode, config) },
            onDismiss = { configMode = null },
        )
    }
}
