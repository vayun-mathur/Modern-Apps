package com.vayunmathur.games.solitaire.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.games.solitaire.data.DrawMode
import com.vayunmathur.games.solitaire.data.GameConfig
import com.vayunmathur.games.solitaire.data.GameMode
import com.vayunmathur.games.solitaire.data.KLONDIKE_DIFFICULTY_ORDER
import com.vayunmathur.games.solitaire.data.KlondikeDifficulty
import com.vayunmathur.games.solitaire.data.passes
import com.vayunmathur.games.solitaire.ui.displayName
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

private val DialogControlMinHeight = 48.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameConfigDialog(
    mode: GameMode,
    onStart: (GameConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var drawMode by rememberSaveable(mode) { mutableStateOf(DrawMode.DRAW_ONE) }
    var klondikeDifficulty by rememberSaveable(mode) { mutableStateOf(KlondikeDifficulty.REGULAR) }
    var relaxed by rememberSaveable(mode) { mutableStateOf(false) }
    var spiderSuits by rememberSaveable(mode) { mutableIntStateOf(4) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                mode.displayName(),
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
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (mode) {
                    GameMode.KLONDIKE -> {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf(
                                DrawMode.DRAW_ONE to R.string.draw_one,
                                DrawMode.DRAW_THREE to R.string.draw_three,
                            ).forEachIndexed { idx, (value, label) ->
                                SegmentedButton(
                                    shape = SegmentedButtonDefaults.itemShape(idx, 2),
                                    onClick = { drawMode = value },
                                    selected = drawMode == value,
                                    modifier = Modifier.heightIn(min = DialogControlMinHeight),
                                ) {
                                    Text(
                                        stringResource(label),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        KlondikePassesRow(klondikeDifficulty) { klondikeDifficulty = it }
                    }
                    GameMode.SPIDER -> {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf(
                                1 to UiR.string.easy,
                                2 to UiR.string.medium,
                                4 to UiR.string.hard,
                            ).forEachIndexed { idx, (value, label) ->
                                SegmentedButton(
                                    shape = SegmentedButtonDefaults.itemShape(idx, 3),
                                    onClick = { spiderSuits = value },
                                    selected = spiderSuits == value,
                                    modifier = Modifier.heightIn(min = DialogControlMinHeight),
                                ) {
                                    Text(
                                        stringResource(label),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    GameMode.PYRAMID -> DifficultyRow(relaxed) { relaxed = it }
                    GameMode.FREECELL -> {}
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onStart(
                        GameConfig(
                            drawMode = drawMode,
                            klondikeDifficulty = klondikeDifficulty,
                            relaxed = relaxed,
                            spiderSuits = spiderSuits,
                        ),
                    )
                },
                modifier = Modifier.heightIn(min = DialogControlMinHeight),
            ) {
                Text(
                    stringResource(UiR.string.new_game),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = DialogControlMinHeight),
            ) {
                Text(stringResource(UiR.string.back))
            }
        },
    )
}

/**
 * Klondike passes through the stock (#911). The caption carries the meaning so each
 * segment can be just the count, which keeps four options on one row in a phone
 * dialog; the spoken label is the full phrase ("3 passes", "Unlimited passes").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KlondikePassesRow(
    selected: KlondikeDifficulty,
    onChange: (KlondikeDifficulty) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(R.string.stock_passes),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            KLONDIKE_DIFFICULTY_ORDER.forEachIndexed { idx, value ->
                val passes = value.passes()
                val spoken =
                    if (passes == null) {
                        stringResource(R.string.passes_unlimited)
                    } else {
                        pluralStringResource(R.plurals.passes_count, passes, passes)
                    }
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(idx, KLONDIKE_DIFFICULTY_ORDER.size),
                    onClick = { onChange(value) },
                    selected = selected == value,
                    modifier =
                        Modifier
                            .heightIn(min = DialogControlMinHeight)
                            .semantics { contentDescription = spoken },
                ) {
                    Text(
                        passes?.toString() ?: "\u221E",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DifficultyRow(
    relaxed: Boolean,
    onChange: (Boolean) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(
            false to R.string.mode_original,
            true to R.string.mode_relaxed,
        ).forEachIndexed { idx, (value, label) ->
            SegmentedButton(
                shape = SegmentedButtonDefaults.itemShape(idx, 2),
                onClick = { onChange(value) },
                selected = relaxed == value,
                modifier = Modifier.heightIn(min = DialogControlMinHeight),
            ) {
                Text(
                    stringResource(label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
