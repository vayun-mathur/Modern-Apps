package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.findfamily.R
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconRingDevice
import com.vayunmathur.library.ui.IconWatch
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import androidx.compose.ui.graphics.Color

/**
 * The owner's paired watch as a device — not a person. Shown only on the
 * owner's phone from the conduit watch fix; members never receive this
 * location (they always receive the phone's position).
 */
@Composable
fun WatchDeviceCard(
    watchLocation: WearWatchLocation?,
    ringing: Boolean,
    onRingWatch: () -> Unit,
    onStopRinging: () -> Unit,
    onFindWatch: () -> Unit = {},
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ListItem(
                leadingContent = { IconWatch() },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                content = { Text(stringResource(R.string.your_watch), style = MaterialTheme.typography.titleMediumEmphasized) },
                supportingContent = {
                    Text(
                        if (watchLocation == null) {
                            stringResource(R.string.watch_device_no_location)
                        } else {
                            val age = watchLocationAgeLabel(watchLocation.updatedAtMillis, System.currentTimeMillis())
                            val battery = if (watchLocation.batteryPercent >= 0) " · ${watchLocation.batteryPercent}%" else ""
                            stringResource(R.string.watch_device_location, age) + battery +
                                " · ${watchLocation.latE7 / 1e7}, ${watchLocation.lonE7 / 1e7}"
                        },
                    )
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRingWatch, modifier = Modifier.weight(1f)) {
                    IconRingDevice()
                    Text(stringResource(R.string.ring_watch))
                }
                OutlinedButton(onClick = onFindWatch, modifier = Modifier.weight(1f)) {
                    IconWatch()
                    Text(stringResource(R.string.find_watch))
                }
                if (ringing) {
                    OutlinedButton(onClick = onStopRinging, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.stop_ringing))
                    }
                }
            }
        }
    }
}

internal fun watchLocationAgeLabel(updatedAtMillis: Long, nowMillis: Long): String = when {
    updatedAtMillis <= 0L -> "not yet received"
    nowMillis - updatedAtMillis < 60_000L -> "just now"
    nowMillis - updatedAtMillis < 3_600_000L -> "${(nowMillis - updatedAtMillis) / 60_000L}m ago"
    else -> "${(nowMillis - updatedAtMillis) / 3_600_000L}h ago"
}
