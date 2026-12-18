package com.vayunmathur.remote.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.library.ui.IconRemote
import com.vayunmathur.library.ui.IconTv
import com.vayunmathur.library.ui.IconWifiOff
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.remote.R
import com.vayunmathur.remote.domain.DiscoveredTv
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.platform.DeviceListUiState

/** Minimalist TV list showing paired Google TVs and nearby unpaired TVs on Wi-Fi. */
@Composable
fun DeviceListScreen(
    state: DeviceListUiState,
    onRefresh: () -> Unit,
    onRequestLocalNetwork: () -> Unit,
    onOpenSavedTv: (SavedTv) -> Unit,
    onPairDiscovered: (DiscoveredTv) -> Unit,
    onAddManual: () -> Unit,
) {
    val refreshA11y = stringResource(R.string.a11y_refresh)
    val addManualA11y = stringResource(R.string.device_action_add_manual)
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.semantics { contentDescription = refreshA11y },
            ) {
                IconRefresh()
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddManual,
                modifier = Modifier.semantics { contentDescription = addManualA11y },
            ) {
                IconAdd()
            }
        },
        isRefreshing = state.isScanning,
        onRefresh = onRefresh,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(top = Spacing.sm, bottom = 88.dp),
        ) {
            if (state.localNetworkBlocked) {
                item(key = "local-net-banner") {
                    LocalNetworkBanner(
                        onGrant = onRequestLocalNetwork,
                        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    )
                }
            }

            if (state.savedTvs.isNotEmpty()) {
                item(key = "saved-header") {
                    SectionHeader(stringResource(R.string.section_saved_tvs))
                }
                items(state.savedTvs, key = { "saved-${it.id}" }) { tv ->
                    ListItem(
                        modifier = Modifier.clickable { onOpenSavedTv(tv) },
                        leadingContent = { IconTv() },
                        headlineContent = { Text(tv.name) },
                        supportingContent = {
                            Text(stringResource(R.string.device_paired_host, tv.host, tv.port))
                        },
                        trailingContent = { IconChevronRight() },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = Spacing.lg))
                }
            }

            if (state.nearbyUnpairedTvs.isNotEmpty()) {
                item(key = "nearby-header") {
                    SectionHeader(stringResource(R.string.section_nearby_tvs))
                }
                items(state.nearbyUnpairedTvs, key = { "nearby-${it.instanceName}-${it.host}" }) { tv ->
                    ListItem(
                        modifier = Modifier.clickable { onPairDiscovered(tv) },
                        leadingContent = { IconTv() },
                        headlineContent = { Text(tv.displayName) },
                        supportingContent = { Text("${tv.host}:${tv.port}") },
                        trailingContent = {
                            TextButton(onClick = { onPairDiscovered(tv) }) {
                                Text(stringResource(R.string.device_action_pair))
                            }
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = Spacing.lg))
                }
            }

            if (state.savedTvs.isEmpty() && state.nearbyUnpairedTvs.isEmpty() && !state.localNetworkBlocked) {
                item(key = "empty") {
                    EmptyDeviceList(
                        isScanning = state.isScanning,
                        onAddManual = onAddManual,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
    )
}

@Composable
private fun LocalNetworkBanner(
    onGrant: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                IconWifiOff(tint = MaterialTheme.colorScheme.onErrorContainer)
                Text(
                    text = stringResource(R.string.local_network_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = stringResource(R.string.local_network_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Button(onClick = onGrant) {
                Text(stringResource(R.string.local_network_grant))
            }
        }
    }
}

@Composable
private fun EmptyDeviceList(
    isScanning: Boolean,
    onAddManual: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xxl, horizontal = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        IconRemote(
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text =
                if (isScanning) {
                    stringResource(R.string.device_list_scanning)
                } else {
                    stringResource(R.string.device_list_empty_title)
                },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.device_list_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onAddManual) {
            Text(stringResource(R.string.device_action_add_manual))
        }
    }
}
