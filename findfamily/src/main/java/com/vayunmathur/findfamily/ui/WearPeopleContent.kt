package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.findfamily.domain.wearPersonSecondarySummary
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconRingDevice
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.findfamily.WearAlertKind
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.wearSnapshotIsStale
import kotlinx.coroutines.launch

/** Stateless people home behind [WearPeopleScreen]: snapshot/connection/instant are parameters for previews. */
@Composable
internal fun WearPeopleContent(
    snapshot: WearFindFamilySnapshot,
    connected: Boolean,
    nowMillis: Long,
    onOpenPerson: (Long) -> Unit,
    onOpenMap: () -> Unit,
    onStopSharing: suspend () -> Boolean,
    onRingPhone: suspend () -> Boolean = { false },
    onFindPhone: suspend () -> Boolean = { false },
    uwbState: DeviceUwbState = DeviceUwbState.Searching,
    ringing: Boolean = false,
    onStopRinging: () -> Unit = {},
    uwbActive: Boolean = false,
    onStopFindingPhone: () -> Unit = {},
    showLocationPermissionPrompt: Boolean = false,
    onRequestLocationPermission: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    val requestedText = stringResource(R.string.wear_requested)
    val noPhoneText = stringResource(R.string.wear_no_phone)
    val noLocationText = stringResource(R.string.wear_no_location)
    val now = nowMillis
    val self = snapshot.people.firstOrNull { it.isSelf }
    val listState = rememberScalingLazyListState()

    ScalingLazyColumn(state = listState) {
        item {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        item {
            Text(
                if (snapshot.sharingEnabled) stringResource(R.string.wear_sharing_on)
                else stringResource(R.string.wear_sharing_off),
                style = MaterialTheme.typography.body2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
        if (showLocationPermissionPrompt) {
            item {
                Chip(
                    onClick = onRequestLocationPermission,
                    label = {
                        Text(
                            stringResource(R.string.wear_allow_location),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
        if (!connected) {
            item {
                Text(
                    stringResource(R.string.wear_offline),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else if (wearSnapshotIsStale(snapshot, now)) {
            item {
                Text(
                    stringResource(R.string.wear_stale_snapshot),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
        if (snapshot.truncated) {
            item {
                Text(
                    stringResource(R.string.wear_truncated, snapshot.people.size, snapshot.totalPeople),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
        }
        note?.let { text ->
            item {
                Text(
                    text,
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
        }
        if (snapshot.people.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            items(snapshot.people, key = { it.id }) { person ->
                val secondary = wearPersonSecondarySummary(self, person, now, noLocationText)
                Chip(
                    onClick = { onOpenPerson(person.id) },
                    label = {
                        Text(
                            if (person.isSelf) "${person.name} (${stringResource(R.string.wear_you)})" else person.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = {
                        Text(secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
        // Alerts: current saved-place state + no-show rows from the phone.
        if (snapshot.alerts.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_alerts),
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            itemsIndexed(
                snapshot.alerts.take(10),
                key = { index, alert -> "${alert.kind}-${alert.personId}-${alert.atMillis}-$index" },
            ) { _, alert ->
                val personName = snapshot.people.firstOrNull { it.id == alert.personId }?.name ?: "?"
                Text(
                    when (alert.kind) {
                        WearAlertKind.AT_PLACE -> "$personName at ${alert.placeLabel}"
                        WearAlertKind.NOSHOW ->
                            if (alert.fired) "$personName did not arrive${if (alert.placeLabel.isNotBlank()) " at ${alert.placeLabel}" else ""}"
                            else "$personName expected${if (alert.placeLabel.isNotBlank()) " at ${alert.placeLabel}" else ""}"
                    },
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
        }
        if (ringing) {
            item {
                WearFilledButton(
                    label = stringResource(R.string.stop_ringing),
                    onClick = onStopRinging,
                    icon = { IconRingDevice(tint = LocalContentColor.current) },
                )
            }
        }
        if (uwbActive || uwbState is DeviceUwbState.Ranging) {
            item {
                WearFilledButton(
                    label = stringResource(R.string.wear_stop_finding),
                    onClick = onStopFindingPhone,
                    icon = { IconClose(tint = LocalContentColor.current) },
                )
            }
        } else {
            item {
                WearFilledButton(
                    label = stringResource(R.string.find_phone),
                    onClick = {
                        scope.launch {
                            note = if (onFindPhone()) requestedText else noPhoneText
                        }
                    },
                    icon = { IconRingDevice(tint = LocalContentColor.current) },
                )
            }
        }
        if (uwbState is DeviceUwbState.Ranging) {
            item {
                Text(
                    "%.1f m".format(uwbState.distanceMeters) + if (uwbState.stale) " (stale)" else "",
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
        if (uwbState is DeviceUwbState.Unavailable) {
            item {
                Text(
                    stringResource(R.string.uwb_unavailable_pair),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
        item {
            WearFilledButton(
                label = stringResource(R.string.ring_phone),
                onClick = {
                    scope.launch {
                        note = if (onRingPhone()) requestedText else noPhoneText
                    }
                },
                icon = { IconRingDevice(tint = LocalContentColor.current) },
            )
        }
        item {
            Chip(
                onClick = onOpenMap,
                label = { Text(stringResource(R.string.wear_map), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = ChipDefaults.primaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
        item {
            Chip(
                onClick = {
                    scope.launch {
                        note = if (onStopSharing()) requestedText else noPhoneText
                    }
                },
                label = { Text(stringResource(R.string.wear_stop_sharing), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = ChipDefaults.secondaryChipColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }
    }
}
