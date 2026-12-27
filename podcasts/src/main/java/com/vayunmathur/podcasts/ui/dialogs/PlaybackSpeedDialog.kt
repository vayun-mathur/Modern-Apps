package com.vayunmathur.podcasts.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.podcasts.R
import com.vayunmathur.podcasts.domain.PlaybackDomain
import kotlin.math.abs

/** Dialog selecting pitch-corrected playback speed from `0.5×` to `3.0×`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaybackSpeedDialog(
    currentSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val clamped = PlaybackDomain.clampSpeed(currentSpeed)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_speed_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = PlaybackDomain.formatSpeed(clamped),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Slider(
                    value = clamped,
                    onValueChange = { onSelectSpeed(PlaybackDomain.clampSpeed(it)) },
                    valueRange = PlaybackDomain.MIN_SPEED..PlaybackDomain.MAX_SPEED,
                    steps = 49,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PlaybackDomain.SPEED_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = abs(clamped - preset) < 0.02f,
                            onClick = { onSelectSpeed(preset) },
                            label = { Text(PlaybackDomain.formatSpeed(preset)) },
                        )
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
