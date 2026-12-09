package com.vayunmathur.watch.wear.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.Text
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.watch.wear.R

/** Pure rendering of a conduit snapshot (also the screenshot fixture surface). */
@Composable
fun WatchWearStatusContent(
    snapshot: ConduitSnapshot,
    onOpenFaces: () -> Unit = {},
    onRequestBluetoothPermission: () -> Unit = {},
) {
    ScalingLazyColumn(
        state = rememberScalingLazyListState(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        item {
            ListHeader {
                Text(stringResource(R.string.app_name), textAlign = TextAlign.Center)
            }
        }
        item {
            Text(
                stringResource(R.string.link_state, snapshot.linkState),
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        if (snapshot.linkState == ConduitProtocol.STATUS_PERMISSION_MISSING) {
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    onClick = onRequestBluetoothPermission,
                    label = { Text(stringResource(R.string.grant_bluetooth_permission)) },
                )
            }
        }
        item {
            Chip(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                onClick = onOpenFaces,
                label = { Text(stringResource(R.string.watch_faces)) },
            )
        }
        item {
            Text(
                stringResource(R.string.registered_apps),
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        if (snapshot.registeredApps.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.no_apps),
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        } else {
            snapshot.registeredApps.sorted().forEach { appId ->
                item {
                    val counters = snapshot.counters[appId]
                    Text(
                        if (counters == null) appId else stringResource(
                            R.string.app_traffic, appId,
                            counters.messagesOut + counters.messagesIn,
                            counters.dataOut + counters.dataIn,
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }
}
