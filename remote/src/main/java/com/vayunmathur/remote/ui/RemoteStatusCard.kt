package com.vayunmathur.remote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.ConnectionStatus
import com.vayunmathur.remote.domain.TvKeyCode
import com.vayunmathur.remote.platform.RemoteScreenUiState

/** Minimalist inline connection status, active app, and live TV volume readout. */
@Composable
fun RemoteStatusCard(
    state: RemoteScreenUiState,
    onReconnect: () -> Unit,
    onRepair: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusText =
        when (state.session.status) {
            ConnectionStatus.CONNECTED ->
                if (state.session.poweredOn) {
                    stringResource(R.string.status_connected)
                } else {
                    stringResource(R.string.status_standby)
                }
            ConnectionStatus.CONNECTING -> stringResource(R.string.status_connecting)
            ConnectionStatus.RECONNECTING -> stringResource(R.string.status_reconnecting)
            ConnectionStatus.DISCONNECTED -> stringResource(R.string.status_disconnected)
            ConnectionStatus.PAIRING_REQUIRED -> stringResource(R.string.status_pairing_required)
            ConnectionStatus.CERT_MISMATCH -> stringResource(R.string.status_cert_mismatch)
        }
    val needsRepair =
        state.session.status == ConnectionStatus.PAIRING_REQUIRED ||
            state.session.status == ConnectionStatus.CERT_MISMATCH
    val activeApp = TvKeyCode.friendlyAppName(state.session.activeAppPackage)
    val leftLine =
        if (state.session.status == ConnectionStatus.CONNECTED && activeApp.isNotEmpty()) {
            stringResource(R.string.remote_active_app, activeApp)
        } else {
            statusText
        }

    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = leftLine,
            style = MaterialTheme.typography.bodySmall,
            color =
                if (needsRepair) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
        )
        when {
            needsRepair ->
                TextButton(onClick = onRepair) {
                    Text(stringResource(R.string.remote_repair))
                }
            state.session.status == ConnectionStatus.DISCONNECTED ->
                TextButton(onClick = onReconnect) {
                    Text(stringResource(R.string.remote_reconnect))
                }
            state.session.volume.known -> {
                val vol = state.session.volume
                val readout =
                    if (vol.muted) {
                        stringResource(R.string.control_volume_muted)
                    } else {
                        stringResource(R.string.control_volume_level, vol.level, vol.max)
                    }
                Text(
                    text = readout,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
