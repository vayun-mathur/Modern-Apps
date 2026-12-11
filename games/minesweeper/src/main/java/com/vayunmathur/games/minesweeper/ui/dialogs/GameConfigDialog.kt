package com.vayunmathur.games.minesweeper.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.minesweeper.R
import com.vayunmathur.games.minesweeper.data.BoardSize
import com.vayunmathur.games.minesweeper.data.Difficulty
import com.vayunmathur.games.minesweeper.data.GameConfig
import com.vayunmathur.games.minesweeper.ui.displayName
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR

private val MinTouchTarget = 48.dp

/**
 * Picks the field size and mine density for a new game.
 *
 * Both choices are local state preserved across rotation and process death via [rememberSaveable]:
 * nothing reaches the ViewModel until the player confirms, so backing out cannot disturb a field
 * already in progress. The resulting mine count is shown live, because "Hard" means little without
 * knowing it is 33 mines in 168 cells.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameConfigDialog(
    initial: GameConfig,
    onStart: (GameConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var size by rememberSaveable(initial) { mutableStateOf(initial.size) }
    var difficulty by rememberSaveable(initial) { mutableStateOf(initial.difficulty) }
    val mineCount = difficulty.mineCount(size)
    val cellCount = size.cellCount
    val mineSummaryDescription = stringResource(R.string.cd_mine_summary, mineCount, cellCount)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_field)) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Text(
                    stringResource(R.string.field_size),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.semantics { heading() },
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    BoardSize.entries.forEachIndexed { index, value ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(index, BoardSize.entries.size),
                            onClick = { size = value },
                            selected = size == value,
                            modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget),
                        ) {
                            Text(
                                value.displayName(),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Text(
                    stringResource(R.string.difficulty),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.semantics { heading() },
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Difficulty.entries.forEachIndexed { index, value ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(index, Difficulty.entries.size),
                            onClick = { difficulty = value },
                            selected = difficulty == value,
                            modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget),
                        ) {
                            Text(
                                value.displayName(),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Text(
                    "$mineCount / $cellCount",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier.semantics {
                            contentDescription = mineSummaryDescription
                            liveRegion = LiveRegionMode.Polite
                        },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onStart(GameConfig(size, difficulty)) },
                modifier = Modifier.heightIn(min = MinTouchTarget),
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
                modifier = Modifier.heightIn(min = MinTouchTarget),
            ) {
                Text(
                    stringResource(UiR.string.back),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}
