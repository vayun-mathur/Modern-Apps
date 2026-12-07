package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.platform.ClientPhase
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Phone start screen: hubs found on this Wi-Fi, plus the remembered hub.
 *
 * Open LAN join: tapping a hub connects with no pairing code. With no hub
 * found the screen says so and offers a fresh browse; it never invents a
 * hub or claims a connection that did not happen.
 */
@Composable
fun HubPickerScreen(
    hubs: List<DiscoveredHub>,
    lastHub: RememberedHub?,
    phase: ClientPhase,
    status: String,
    onPick: (DiscoveredHub) -> Unit,
    onRetry: () -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = phase == ClientPhase.SEARCHING || phase == ClientPhase.CONNECTING,
        onRefresh = onRetry,
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (status.isNotBlank()) {
                Text(status, color = MaterialTheme.colorScheme.error)
            }
            Text(
                stringResource(R.string.picker_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hubs.isEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.picker_none_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(stringResource(R.string.picker_none_body))
                        Button(onClick = onRetry) { Text(stringResource(R.string.picker_retry)) }
                    }
                }
            }
            hubs.forEach { hub ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(hub.name) },
                        supportingContent = { Text("${hub.host}:${hub.port}") },
                        leadingContent = { IconTv() },
                        trailingContent = {
                            Button(onClick = { onPick(hub) }) { Text(stringResource(R.string.picker_connect)) }
                        },
                    )
                }
            }
            if (lastHub != null && hubs.none { it.hubId == lastHub.hubId }) {
                Text(
                    stringResource(R.string.picker_last_hub, lastHub.name),
                    style = MaterialTheme.typography.titleSmall,
                )
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(lastHub.name) },
                        supportingContent = { Text("${lastHub.host}:${lastHub.port}") },
                        leadingContent = { IconHome() },
                        trailingContent = {
                            Button(
                                onClick = {
                                    onPick(DiscoveredHub(lastHub.hubId, lastHub.name, lastHub.host, lastHub.port))
                                },
                            ) { Text(stringResource(R.string.picker_connect)) }
                        },
                    )
                }
            }
        }
    }
}
