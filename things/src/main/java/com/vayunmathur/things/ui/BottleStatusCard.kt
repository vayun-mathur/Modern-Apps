package com.vayunmathur.things.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.things.R
import com.vayunmathur.things.platform.DeviceController.LinkState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun BottleStatusCard(
    link: LinkState,
    connectionState: String,
    tempC: Int?,
    tds: Int?,
    batteryPct: Int?,
    charging: Boolean,
    volumePct: Int?,
    lastUpdatedMillis: Long?,
    onForget: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                stringResource(R.string.bottle_status),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            LinkStatusText(link, connectionState)
            val hasData = tempC != null || tds != null || batteryPct != null || volumePct != null
            if (!hasData) {
                Text(
                    stringResource(R.string.waiting_for_data),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                if (batteryPct != null) {
                    val battery =
                        if (charging) {
                            stringResource(R.string.battery_charging, batteryPct)
                        } else {
                            stringResource(R.string.percent, batteryPct)
                        }
                    StatusRow(stringResource(R.string.label_battery), battery)
                }
                if (volumePct != null) {
                    StatusRow(stringResource(R.string.label_water_level), stringResource(R.string.percent, volumePct))
                }
                if (tempC != null) {
                    StatusRow(stringResource(R.string.label_temperature), stringResource(R.string.temperature_c, tempC))
                }
                if (tds != null) {
                    StatusRow(stringResource(R.string.label_purity), stringResource(R.string.purity_ppm, tds))
                }
            }
            if (lastUpdatedMillis != null) {
                val time = remember(lastUpdatedMillis) { formatClockTime(lastUpdatedMillis) }
                Text(
                    stringResource(R.string.last_updated, time),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(onClick = onForget) {
                Text(
                    stringResource(R.string.forget_device),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val CLOCK_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

private fun formatClockTime(millis: Long): String =
    Instant
        .ofEpochMilli(millis)
        .atZone(ZoneId.systemDefault())
        .toLocalTime()
        .format(CLOCK_TIME_FORMATTER)
