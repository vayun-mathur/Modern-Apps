package com.vayunmathur.podcasts.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RadioButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.domain.PlaybackDomain
import com.vayunmathur.podcasts.domain.SleepTimerMode
import com.vayunmathur.podcasts.domain.SleepTimerState

/** Dialog choosing a sleep timer preset (`Off`, `5/15/30/45/60 min`, `End of episode`). */
@Composable
fun SleepTimerDialog(
    currentState: SleepTimerState,
    onSelectMode: (SleepTimerMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val options: List<Pair<SleepTimerMode, String>> =
        buildList {
            add(SleepTimerMode.Off to stringResource(R.string.sleep_timer_off))
            PlaybackDomain.SLEEP_TIMER_MINUTES.forEach { mins ->
                add(SleepTimerMode.Minutes(mins) to stringResource(R.string.sleep_timer_minutes, mins))
            }
            add(SleepTimerMode.EndOfEpisode to stringResource(R.string.sleep_timer_end_of_episode))
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_sleep_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (currentState.mode is SleepTimerMode.Minutes && currentState.remainingMs > 0L) {
                    Text(
                        text =
                            stringResource(
                                R.string.sleep_timer_remaining,
                                PlaybackDomain.formatDuration(currentState.remainingMs),
                            ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                options.forEach { (mode, label) ->
                    val selected = currentState.mode == mode
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectMode(mode)
                                    onDismiss()
                                }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = {
                                onSelectMode(mode)
                                onDismiss()
                            },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
    )
}
