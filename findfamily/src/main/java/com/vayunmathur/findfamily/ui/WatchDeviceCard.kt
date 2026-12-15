package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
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
                content = {
                    Text(
                        stringResource(R.string.your_watch),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    if (watchLocation == null) {
                        Text(
                            stringResource(R.string.watch_device_no_location),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        val age = watchLocationAgeLabel(watchLocation.updatedAtMillis, System.currentTimeMillis())
                        Row {
                            Text(
                                stringResource(R.string.watch_device_location, age),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (watchLocation.batteryPercent >= 0) {
                                Text(" · ", maxLines = 1)
                                Text(
                                    stringResource(R.string.watch_device_battery, watchLocation.batteryPercent),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRingWatch, modifier = Modifier.weight(1f)) {
                    IconRingDevice()
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ring_watch), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = onFindWatch, modifier = Modifier.weight(1f)) {
                    IconWatch()
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.find_watch), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (ringing) {
                OutlinedButton(onClick = onStopRinging, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.stop_ringing), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
