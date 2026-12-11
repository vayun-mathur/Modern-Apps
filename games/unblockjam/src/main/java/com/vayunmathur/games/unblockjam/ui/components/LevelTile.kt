package com.vayunmathur.games.unblockjam.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.LevelStats

/** One puzzle tile in the level selector grid, showing completion/optimal badge and state semantics. */
@Composable
internal fun LevelTile(
    number: Int,
    levelStat: LevelStats?,
    optimalMoves: Int,
    optimalState: String,
    completedState: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val completionState =
        when {
            levelStat == null -> null
            levelStat.bestScore <= optimalMoves -> optimalState
            else -> completedState
        }
    Card(
        onClick = onClick,
        modifier =
            modifier
                .fillMaxWidth()
                .semantics {
                    if (completionState != null) stateDescription = completionState
                },
        colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.size(20.dp))
            Text(
                text = "$number",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier
                    .size(20.dp)
                    .clearAndSetSemantics {},
                Alignment.Center,
            ) {
                when {
                    levelStat == null -> return@Box
                    levelStat.bestScore <= optimalMoves -> IconStar()
                    else -> IconCheck()
                }
            }
        }
    }
}
