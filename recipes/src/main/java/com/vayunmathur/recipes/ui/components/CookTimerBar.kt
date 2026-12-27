package com.vayunmathur.recipes.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconRestartAlt
import com.vayunmathur.library.ui.IconTimer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.StepTimerParser
import com.vayunmathur.recipes.platform.ActiveCookTimer

/** Live countdown row for an active Cook Mode timer with play/pause, reset, and dismiss controls. */
@Composable
fun CookTimerBar(
    timer: ActiveCookTimer,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor =
        if (timer.isFinished) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        }
    val contentColor =
        if (timer.isFinished) {
            MaterialTheme.colorScheme.onTertiaryContainer
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IconTimer(tint = contentColor)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = timer.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor,
                )
                Text(
                    text =
                        if (timer.isFinished) {
                            stringResource(R.string.cook_timer_done)
                        } else {
                            StepTimerParser.formatClock(timer.remainingSeconds)
                        },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                )
            }
            if (!timer.isFinished) {
                IconButton(onClick = onToggle) {
                    if (timer.isRunning) IconPause(tint = contentColor) else IconPlay(tint = contentColor)
                }
            }
            IconButton(onClick = onReset) {
                IconRestartAlt(tint = contentColor)
            }
            IconButton(onClick = onDismiss) {
                IconClose(tint = contentColor)
            }
        }
    }
}
