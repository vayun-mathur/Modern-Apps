package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.Route
import com.vayunmathur.games.solitaire.data.CardColorScheme
import com.vayunmathur.games.solitaire.data.GameConfig
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.GameStats
import com.vayunmathur.games.solitaire.platform.SolitaireViewModel
import com.vayunmathur.games.solitaire.platform.hasActiveGame
import com.vayunmathur.games.solitaire.platform.setCardColorScheme
import com.vayunmathur.games.solitaire.ui.dialogs.GameConfigDialog
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.game.GameTopBarActions
import com.vayunmathur.library.ui.game.formatDuration
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.util.NavBackStack

private val HomeExpandedMaxWidth = 960.dp
private val MinTouchTargetHeight = 48.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    backStack: NavBackStack<Route>,
    viewModel: SolitaireViewModel,
) {
    var showGamePicker by rememberSaveable { mutableStateOf(false) }
    var configMode by rememberSaveable { mutableStateOf<GameMode?>(null) }
    val mediumWidth = isMediumWidth()
    val startGame = { mode: GameMode, config: GameConfig ->
        showGamePicker = false
        configMode = null
        if (viewModel.hasActiveGame()) viewModel.giveUp()
        viewModel.selectMode(mode, config)
        backStack.add(Route.Game(mode))
    }
    val uiState by viewModel.uiState.collectAsState()
    val persistedMode by viewModel.resumableMode.collectAsState()
    val cardColorScheme by viewModel.cardColorScheme.collectAsState()
    val continueMode =
        (if (viewModel.hasActiveGame()) uiState.gameMode else null) ?: persistedMode
    HomeScreenContent(
        continueMode = continueMode,
        cardColorScheme = cardColorScheme,
        statsForMode = { mode -> viewModel.getStats(mode) },
        onCardColorSchemeChange = { viewModel.setCardColorScheme(it) },
        onOpenGameCenter = { backStack.add(Route.GameCenter) },
        onContinue = { mode -> backStack.add(Route.Game(mode)) },
        onNewGame = { showGamePicker = true },
    )
    if (showGamePicker) {
        ModePickerDialog(
            wideLayout = mediumWidth,
            onPickMode = { mode ->
                if (mode == GameMode.FREECELL) {
                    startGame(mode, GameConfig())
                } else {
                    showGamePicker = false
                    configMode = mode
                }
            },
            onDismiss = { showGamePicker = false },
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreenContent(
    continueMode: GameMode?,
    cardColorScheme: CardColorScheme = CardColorScheme.TWO_COLOUR,
    statsForMode: (GameMode) -> GameStats,
    onCardColorSchemeChange: (CardColorScheme) -> Unit = {},
    onOpenGameCenter: () -> Unit,
    onContinue: (GameMode) -> Unit,
    onNewGame: () -> Unit,
) {
    val expandedWidth = isExpandedWidth()
    val mediumWidth = isMediumWidth()
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            GameTopBarActions(
                onOpenGameCenter = onOpenGameCenter,
            )
        },
    ) { paddingValues ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(paddingValues),
            maxWidth = if (expandedWidth) HomeExpandedMaxWidth else DesktopContentMaxWidth,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomePrimaryActions(
                    continueMode = continueMode,
                    sideBySide = mediumWidth,
                    onContinue = onContinue,
                    onNewGame = onNewGame,
                )
                SettingsSwitchRow(
                    title = stringResource(R.string.four_color_deck),
                    supportingText = stringResource(R.string.four_color_deck_description),
                    checked = cardColorScheme == CardColorScheme.FOUR_COLOUR,
                    onCheckedChange = { enabled ->
                        onCardColorSchemeChange(
                            if (enabled) CardColorScheme.FOUR_COLOUR else CardColorScheme.TWO_COLOUR,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                val columns = if (expandedWidth) GameMode.entries.size else 2
                GameMode.entries.chunked(columns).forEach { rowModes ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowModes.forEach { mode ->
                            ModeStatsCard(
                                mode = mode,
                                stats = statsForMode(mode),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomePrimaryActions(
    continueMode: GameMode?,
    sideBySide: Boolean,
    onContinue: (GameMode) -> Unit,
    onNewGame: () -> Unit,
) {
    if (continueMode != null && sideBySide) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = { onContinue(continueMode) },
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = MinTouchTargetHeight),
            ) {
                Text(
                    stringResource(R.string.continue_label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onNewGame,
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = MinTouchTargetHeight),
            ) {
                Text(
                    stringResource(R.string.new_game),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        if (continueMode != null) {
            Button(
                onClick = { onContinue(continueMode) },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = MinTouchTargetHeight),
            ) {
                Text(
                    stringResource(R.string.continue_label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Button(
            onClick = onNewGame,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MinTouchTargetHeight),
        ) {
            Text(
                stringResource(R.string.new_game),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModeStatsCard(
    mode: GameMode,
    stats: GameStats,
    modifier: Modifier = Modifier,
) {
    val modeName = mode.displayName()
    Card(
        modifier,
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
                modifier = Modifier.semantics { heading() },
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

@Composable
internal fun ModePickerDialog(
    wideLayout: Boolean,
    onPickMode: (GameMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.select_mode),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (wideLayout) {
                    GameMode.entries.chunked(2).forEach { rowModes ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowModes.forEach { mode ->
                                Button(
                                    onClick = { onPickMode(mode) },
                                    modifier =
                                        Modifier
                                            .weight(1f)
                                            .heightIn(min = MinTouchTargetHeight),
                                ) {
                                    Text(
                                        mode.displayName(),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (rowModes.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else {
                    GameMode.entries.forEach { mode ->
                        Button(
                            onClick = { onPickMode(mode) },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = MinTouchTargetHeight),
                        ) {
                            Text(
                                mode.displayName(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.back))
            }
        },
    )
}
