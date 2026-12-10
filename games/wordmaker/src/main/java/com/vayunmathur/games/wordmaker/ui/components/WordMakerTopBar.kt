package com.vayunmathur.games.wordmaker.ui.components

import androidx.compose.runtime.Composable
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.library.ui.CenterAlignedTopAppBar
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.game.GameTopBarActions

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordMakerTopBar(
    gameMode: GameMode,
    onModeSelected: (GameMode) -> Unit,
    onOpenGameCenter: () -> Unit,
    onOpenSettings: () -> Unit,
    levelNumber: Int? = null,
) {
    CenterAlignedTopAppBar(
        title = {
            WordMakerModeChooser(gameMode, onModeSelected, levelNumber)
        },
        actions = {
            GameTopBarActions(
                onOpenGameCenter = onOpenGameCenter,
                onOpenSettings = onOpenSettings,
            )
        },
    )
}
