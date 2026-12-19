package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.domain.wearFormatDistance
import com.vayunmathur.findfamily.platform.WatchActions
import com.vayunmathur.findfamily.platform.WatchUiState
import com.vayunmathur.library.ui.IconMyLocation
import com.vayunmathur.library.ui.IconRingDevice
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/**
 * Stateless detail panel for the owner's paired watch (`Route.WatchSheet`),
 * modeled after [PersonDetailSheet]: display-only [WatchDeviceCard] header,
 * optional distance/accuracy details, and Find / Ring / Stop Ringing buttons.
 */
@Composable
fun WatchDetailSheet(
    state: WatchUiState,
    actions: WatchActions,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        // Header card is display-only here: the watch is already selected, so
        // tapping it must not look like a dead button.
        WatchDeviceCard(
            watchLocation = state.watchLocation,
            placeName = state.placeName,
            onClick = null,
        )
        val distanceText = state.distanceMeters
            ?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { wearFormatDistance(it) }
            ?.takeIf { it.isNotEmpty() }
            ?.let { stringResource(R.string.watch_detail_distance, it) }
        val accuracyText = state.watchLocation
            ?.accuracyMeters
            ?.takeIf { it >= 0 }
            ?.let { stringResource(R.string.watch_detail_accuracy, it) }
        if (distanceText != null || accuracyText != null) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (distanceText != null) {
                    Text(
                        distanceText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (accuracyText != null) {
                    Text(
                        accuracyText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { actions.findWatch() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            IconMyLocation()
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.find_watch), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(4.dp))
        OutlinedButton(
            onClick = { actions.ringWatch() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            IconRingDevice()
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.ring_watch), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (state.isRinging) {
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = { actions.stopRinging() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.stop_ringing), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
