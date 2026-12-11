package com.vayunmathur.share.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.share.R
import com.vayunmathur.share.domain.protocol.ShareState
import com.vayunmathur.library.ui.R as UiR

@Composable
fun TransferCard(
    endpoint: String,
    state: ShareState,
    bytesSent: Long,
    error: String?,
    onDisconnect: () -> Unit,
) {
    val progressDesc = stringResource(R.string.share_transfer_progress_desc)
    val liveStatus = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.share_sending_to, endpoint),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            when (state) {
                ShareState.Handshaking -> {
                    Text(stringResource(R.string.share_connecting), modifier = liveStatus)
                    LinearProgressIndicator(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = progressDesc },
                    )
                    OutlinedButton(onClick = onDisconnect) { Text(stringResource(UiR.string.cancel)) }
                }
                ShareState.AwaitingAccept -> {
                    Text(stringResource(R.string.share_waiting_for_accept), modifier = liveStatus)
                    LinearProgressIndicator(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = progressDesc },
                    )
                    OutlinedButton(onClick = onDisconnect) { Text(stringResource(UiR.string.cancel)) }
                }
                ShareState.Transferring -> {
                    Text(stringResource(R.string.share_sending_kb, bytesSent / 1024), modifier = liveStatus)
                    LinearProgressIndicator(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = progressDesc },
                    )
                    OutlinedButton(onClick = onDisconnect) { Text(stringResource(UiR.string.cancel)) }
                }
                ShareState.Completed -> {
                    Text(
                        stringResource(R.string.share_sent),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = liveStatus,
                    )
                    Button(onClick = onDisconnect) { Text(stringResource(UiR.string.done)) }
                }
                ShareState.Failed -> {
                    Text(
                        // The native failure reason, which names the phase that broke, rather
                        // than a bare return code.
                        error ?: stringResource(R.string.share_send_failed),
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = liveStatus,
                    )
                    Button(onClick = onDisconnect) { Text(stringResource(UiR.string.dismiss)) }
                }
                ShareState.Unknown -> {
                    Text(stringResource(R.string.share_unknown_state), modifier = liveStatus)
                    OutlinedButton(onClick = onDisconnect) { Text(stringResource(UiR.string.dismiss)) }
                }
            }
            if (error != null && state != ShareState.Failed) {
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = liveStatus,
                )
            }
        }
    }
}
