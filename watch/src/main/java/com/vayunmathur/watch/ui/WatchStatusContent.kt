package com.vayunmathur.watch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.watch.R

/** Pure rendering of a conduit snapshot (also the screenshot fixture surface). */
@Composable
fun WatchStatusContent(
    snapshot: ConduitSnapshot,
    onGrantPermission: () -> Unit,
    onOpenMedia: () -> Unit = {},
    onOpenFaces: () -> Unit = {},
) {
    AppScaffold(title = stringResource(R.string.app_name)) { padding ->
        Column(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.link_state, snapshot.linkState))
                    snapshot.peerLabel?.let { Text(stringResource(R.string.peer_label, it)) }
                    snapshot.reason?.let { Text(it) }
                    if (snapshot.linkState == ConduitProtocol.STATUS_PERMISSION_MISSING) {
                        Button(onClick = onGrantPermission) {
                            Text(stringResource(R.string.grant_permission))
                        }
                    }
                }
            }
            Button(onClick = onOpenMedia) { Text(stringResource(R.string.media_controls)) }
            Button(onClick = onOpenFaces) { Text(stringResource(R.string.watch_faces)) }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.registered_apps))
                    if (snapshot.registeredApps.isEmpty()) {
                        Text(stringResource(R.string.no_apps))
                    } else {
                        snapshot.registeredApps.sorted().forEach { appId -> Text(appId) }
                    }
                    Text(stringResource(R.string.cached_items, snapshot.cachedDataItems))
                }
            }
            snapshot.counters.toSortedMap().forEach { (appId, counters) ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(appId)
                        Text(
                            stringResource(
                                R.string.traffic,
                                counters.messagesOut,
                                counters.messagesIn,
                                counters.dataOut,
                                counters.dataIn,
                                counters.streamsOut,
                                counters.streamsIn,
                            ),
                        )
                    }
                }
            }
        }
    }
}
