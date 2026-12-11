package com.vayunmathur.watch.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.library.wearlink.conduit.ConduitCounters
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.watch.R

@StringRes
internal fun linkStateLabelRes(linkState: String): Int? =
    when (linkState) {
        ConduitProtocol.STATUS_CONNECTED -> R.string.link_state_connected
        ConduitProtocol.STATUS_CONNECTING -> R.string.link_state_connecting
        ConduitProtocol.STATUS_STOPPED -> R.string.link_state_stopped
        ConduitProtocol.STATUS_PERMISSION_MISSING -> R.string.link_state_permission_missing
        ConduitProtocol.STATUS_BLUETOOTH_OFF -> R.string.link_state_bluetooth_off
        ConduitProtocol.STATUS_NO_BONDED_PEER -> R.string.link_state_no_bonded_peer
        ConduitProtocol.STATUS_NOT_INSTALLED -> R.string.link_state_not_installed
        ConduitProtocol.STATUS_UNAVAILABLE -> R.string.link_state_unavailable
        ConduitProtocol.STATUS_FAILED -> R.string.link_state_failed
        else -> null
    }

/** Pure rendering of a conduit snapshot (also the screenshot fixture surface). */
@Composable
fun WatchStatusContent(
    snapshot: ConduitSnapshot,
    onGrantPermission: () -> Unit,
    onOpenMedia: () -> Unit = {},
    onOpenFaces: () -> Unit = {},
) {
    val linkStateText = linkStateLabelRes(snapshot.linkState)?.let { stringResource(it) } ?: snapshot.linkState
    val isWide = isMediumWidth()
    val sortedCounters = snapshot.counters.entries.sortedBy { it.key }
    AppScaffold(title = stringResource(R.string.app_name)) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Text(
                            text = stringResource(R.string.link_state, linkStateText),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        snapshot.peerLabel?.takeIf { it.isNotBlank() }?.let { peer ->
                            Text(
                                text = stringResource(R.string.peer_label, peer),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        snapshot.reason?.takeIf { it.isNotBlank() }?.let { reason ->
                            Text(
                                text = reason,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (snapshot.linkState == ConduitProtocol.STATUS_PERMISSION_MISSING) {
                            Button(onClick = onGrantPermission) {
                                Text(
                                    text = stringResource(R.string.grant_permission),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        FilledTonalButton(onClick = onOpenMedia, modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.media_controls),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FilledTonalButton(onClick = onOpenFaces, modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.watch_faces),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        FilledTonalButton(onClick = onOpenMedia, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.media_controls),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FilledTonalButton(onClick = onOpenFaces, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.watch_faces),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Text(
                            text = stringResource(R.string.registered_apps),
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (snapshot.registeredApps.isEmpty()) {
                            Text(
                                text = stringResource(R.string.no_apps),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            snapshot.registeredApps.sorted().forEach { appId ->
                                Text(
                                    text = appId,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.cached_items, snapshot.cachedDataItems),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (isWide) {
                    sortedCounters.chunked(2).forEach { rowEntries ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                        ) {
                            rowEntries.forEach { (appId, counters) ->
                                TrafficCounterCard(
                                    appId = appId,
                                    counters = counters,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowEntries.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    sortedCounters.forEach { (appId, counters) ->
                        TrafficCounterCard(
                            appId = appId,
                            counters = counters,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrafficCounterCard(
    appId: String,
    counters: ConduitCounters,
    modifier: Modifier = Modifier,
) {
    val spokenTraffic =
        stringResource(
            R.string.traffic_content_description,
            counters.messagesOut,
            counters.messagesIn,
            counters.dataOut,
            counters.dataIn,
            counters.streamsOut,
            counters.streamsIn,
        )
    Card(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Text(
                text = appId,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text =
                    stringResource(
                        R.string.traffic,
                        counters.messagesOut,
                        counters.messagesIn,
                        counters.dataOut,
                        counters.dataIn,
                        counters.streamsOut,
                        counters.streamsIn,
                    ),
                modifier = Modifier.semantics { contentDescription = spokenTraffic },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
