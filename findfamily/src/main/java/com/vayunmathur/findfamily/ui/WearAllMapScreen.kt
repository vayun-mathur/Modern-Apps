package com.vayunmathur.findfamily.ui
import com.vayunmathur.findfamily.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.library.ui.IconMobileArrowRight
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.WearFindFamilyStore
import com.vayunmathur.library.wearlink.findfamily.wearSnapshotIsStale
import com.vayunmathur.findfamily.domain.wearFormatDistance
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot

/**
 * All-people relative map: every located person plotted around the
 * snapshot region centre (you when located), markers keyed by initial
 * in the legend below. No basemap is drawn — relative position only,
 * with snapshot staleness labelled.
 */
@Composable
fun WearAllMapScreen(
    store: WearFindFamilyStore,
    onOpenPerson: (Long) -> Unit,
) {
    val snapshot by store.snapshot.collectAsState()
    val connected by store.connected.collectAsState()
    WearAllMapContent(snapshot = snapshot, connected = connected, nowMillis = System.currentTimeMillis(), onOpenPerson = onOpenPerson)
}

/** Stateless all-map behind [WearAllMapScreen]: snapshot/connection/instant are parameters for previews. */
@Composable
internal fun WearAllMapContent(
    snapshot: WearFindFamilySnapshot,
    connected: Boolean,
    nowMillis: Long,
    onOpenPerson: (Long) -> Unit,
) {
    val now = nowMillis
    val listState = rememberScalingLazyListState()
    val located = snapshot.people.filter { it.latE7 != null && it.lonE7 != null }

    val context = LocalContext.current

    val scope = rememberCoroutineScope()

    ScalingLazyColumn(state = listState) {
        item {
            Text(
                stringResource(R.string.wear_map),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        if (!connected || wearSnapshotIsStale(snapshot, now)) {
            item {
                Text(
                    if (!connected) stringResource(R.string.wear_offline)
                    else stringResource(R.string.wear_stale_snapshot),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
        item {
            Text(
                stringResource(R.string.wear_within_radius, wearFormatDistance(snapshot.region.radiusM.toDouble())),
                style = MaterialTheme.typography.caption2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        if (located.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_no_location),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Box(Modifier.fillMaxWidth().height(190.dp).padding(horizontal = 4.dp)) {
                    WearRelativeCanvas(
                        region = snapshot.region,
                        people = located,
                        nowMillis = now,
                    )
                }
            }
            items(located, key = { it.id }) { person ->
                Chip(
                    onClick = { onOpenPerson(person.id) },
                    label = {
                        Text(
                            "${wearMarkerInitial(person.name)} — ${person.name}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = {
                        Text(
                            person.placeLabel.ifBlank { stringResource(R.string.wear_no_location) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
        wearOpenOnPhoneItem(onClick = { scope.launch { WearLinkBridge.get(context).sendMessage("/findfamily/open-on-phone", ByteArray(0)) } }, icon = { IconMobileArrowRight(tint = LocalContentColor.current) })
    }
}
