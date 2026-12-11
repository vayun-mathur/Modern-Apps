package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.solitaire.R
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.R as UiR

private val ActionMinHeight = 48.dp

@Composable
fun GameActionBar(
    onUndo: () -> Unit,
    onGiveUp: () -> Unit,
    undoEnabled: Boolean,
    modifier: Modifier = Modifier,
    extraContent: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onUndo,
            enabled = undoEnabled,
            modifier = Modifier.heightIn(min = ActionMinHeight),
        ) {
            Text(
                stringResource(UiR.string.undo),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        extraContent()
        Button(
            onClick = onGiveUp,
            modifier = Modifier.heightIn(min = ActionMinHeight),
        ) {
            Text(
                stringResource(R.string.give_up),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
