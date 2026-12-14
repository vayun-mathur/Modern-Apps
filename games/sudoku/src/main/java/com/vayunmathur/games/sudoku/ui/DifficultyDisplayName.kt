package com.vayunmathur.games.sudoku.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.games.sudoku.R
import com.vayunmathur.games.sudoku.data.Difficulty

/**
 * Display names live beside the UI rather than on the enums so `data` stays free of Android types
 * and the enums can be used from the generator and its unit tests without a resource lookup.
 */
@Composable
fun Difficulty.displayName(): String =
    stringResource(
        when (this) {
            Difficulty.EASY -> R.string.easy
            Difficulty.MEDIUM -> R.string.medium
            Difficulty.HARD -> R.string.hard
            Difficulty.EXPERT -> R.string.difficulty_expert
        },
    )
