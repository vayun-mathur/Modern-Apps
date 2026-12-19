package com.vayunmathur.watch.wear.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Text
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.watch.wear.R

private const val STATUS_CONTENT_TAG = "WatchWearStatusContent"

/** Round-safe vertical and horizontal inset padding shared across watch-wear lists. */
internal val WATCH_WEAR_LIST_CONTENT_PADDING =
    PaddingValues(top = 32.dp, bottom = 48.dp, start = 10.dp, end = 10.dp)

/** Maps a wire [ConduitProtocol] status token to its user-facing string resource, or null if unknown. */
@StringRes
internal fun linkStateLabelRes(linkState: String): Int? =
    when (linkState) {
        ConduitProtocol.STATUS_CONNECTED -> R.string.link_state_connected
        ConduitProtocol.STATUS_CONNECTING -> R.string.link_state_connecting
        ConduitProtocol.STATUS_STOPPED -> R.string.link_state_stopped
        ConduitProtocol.STATUS_PERMISSION_MISSING -> R.string.link_state_permission_missing
        ConduitProtocol.STATUS_BLUETOOTH_OFF -> R.string.link_state_bluetooth_off
        ConduitProtocol.STATUS_NO_BONDED_PEER -> R.string.link_state_no_bonded_peer
        ConduitProtocol.STATUS_FAILED -> R.string.link_state_failed
        ConduitProtocol.STATUS_NOT_INSTALLED -> R.string.link_state_not_installed
        ConduitProtocol.STATUS_UNAVAILABLE -> R.string.link_state_unavailable
        else -> null
    }

/** Pure rendering of a conduit snapshot (also the screenshot fixture surface). */
@Composable
fun WatchWearStatusContent(
    snapshot: ConduitSnapshot,
    onOpenFaces: () -> Unit = {},
    onRequestBluetoothPermission: () -> Unit = {},
    onSendBugReport: () -> Unit = {},
    bugReportStatus: String? = null,
) {
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        try {
            focusRequester.requestFocus()
        } catch (e: IllegalStateException) {
            Log.dev(STATUS_CONTENT_TAG, "Status list focus requester not yet attached", e)
        }
    }
    val statusLabel = linkStateLabelRes(snapshot.linkState)?.let { stringResource(it) } ?: snapshot.linkState
    val sortedApps = snapshot.registeredApps.sorted()
    Box(modifier = Modifier.fillMaxSize()) {
        ScalingLazyColumn(
            state = listState,
            contentPadding = WATCH_WEAR_LIST_CONTENT_PADDING,
            autoCentering = AutoCenteringParams(itemIndex = 0),
            rotaryScrollableBehavior = null,
            modifier =
                Modifier
                    .fillMaxSize()
                    .rotaryScrollable(
                        behavior = RotaryScrollableDefaults.behavior(scrollableState = listState),
                        focusRequester = focusRequester,
                    ),
        ) {
            item {
                ListHeader {
                    Text(
                        stringResource(R.string.app_name),
                        modifier = Modifier.semantics { heading() },
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            item {
                Text(
                    stringResource(R.string.link_state, statusLabel),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            snapshot.peerLabel?.takeIf { it.isNotBlank() }?.let { peer ->
                item {
                    Text(
                        peer,
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (snapshot.linkState == ConduitProtocol.STATUS_PERMISSION_MISSING) {
                item {
                    WearFilledButton(
                        label = stringResource(R.string.grant_bluetooth_permission),
                        onClick = onRequestBluetoothPermission,
                    )
                }
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    onClick = onOpenFaces,
                    label = {
                        Text(
                            stringResource(R.string.watch_faces),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
            item {
                ListHeader {
                    Text(
                        stringResource(R.string.registered_apps),
                        modifier = Modifier.semantics { heading() },
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (sortedApps.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.no_apps),
                        style = MaterialTheme.typography.caption1,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                items(sortedApps, key = { "app_$it" }) { appId ->
                    val counters = snapshot.counters[appId]
                    val trafficText =
                        if (counters == null) {
                            appId
                        } else {
                            stringResource(
                                R.string.app_traffic,
                                appId,
                                counters.messagesOut + counters.messagesIn,
                                counters.dataOut + counters.dataIn,
                            )
                        }
                    val spokenTraffic =
                        if (counters == null) {
                            appId
                        } else {
                            stringResource(
                                R.string.app_traffic_cd,
                                appId,
                                counters.messagesOut + counters.messagesIn,
                                counters.dataOut + counters.dataIn,
                            )
                        }
                    Text(
                        trafficText,
                        style = MaterialTheme.typography.caption1,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .semantics { contentDescription = spokenTraffic },
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    onClick = onSendBugReport,
                    label = {
                        Text(
                            stringResource(R.string.send_bug_report),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel =
                        bugReportStatus?.let { status ->
                            {
                                Text(
                                    status,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                )
            }
        }
        PositionIndicator(scalingLazyListState = listState)
    }
}
