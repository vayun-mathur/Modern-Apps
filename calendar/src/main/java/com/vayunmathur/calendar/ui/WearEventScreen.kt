package com.vayunmathur.calendar.ui
import com.vayunmathur.calendar.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import com.vayunmathur.library.ui.IconMobileArrowRight
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.wearlink.wearDeleteItem

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import kotlinx.datetime.TimeZone
import kotlin.time.Instant
import kotlinx.datetime.toLocalDateTime

/** Read-only detail for one occurrence: title, time, location, notes. No editing — see AGENTS.md. */
@Composable
fun WearEventScreen(
    store: WearCalendarStore,
    eventId: Long,
    startMillis: Long,
    onBack: () -> Unit,
) {
    val snapshot by store.snapshot.collectAsState()
    val event = snapshot.events.firstOrNull {
        it.eventId == eventId && it.startMillis == startMillis
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    WearEventContent(
        event = event,
        onDeleteEvent = { eventId ->
            scope.launch {
                WearLinkBridge.get(context).sendMessage(
                    com.vayunmathur.library.wearlink.calendar.WearCalendarProtocol.OP_PATH,
                    com.vayunmathur.library.wearlink.calendar.WearCalendarProtocol.json
                        .encodeToString(
                            com.vayunmathur.library.wearlink.calendar.WearCalendarOp(
                                eventId = eventId,
                            ),
                        ).encodeToByteArray(),
                )
            }
            onBack()
        },
        onBack = onBack,
    )
}

/**
 * Stateless event detail behind [WearEventScreen]: the event is a parameter, so
 * Compose previews (src/screenshotTest) render a literal fixture with no store.
 */
@Composable
internal fun WearEventContent(
    event: WearCalendarEvent?,
    onDeleteEvent: (Long) -> Unit = {},
    onBack: () -> Unit,
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    val zone = remember { TimeZone.currentSystemDefault() }
    val listState = rememberScalingLazyListState()

    val context = LocalContext.current

    val scope = rememberCoroutineScope()

    ScalingLazyColumn(state = listState) {
        if (event == null) {
            item {
                Text(
                    stringResource(R.string.wear_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Text(
                    event.title,
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
            item {
                val day = Instant.fromEpochMilliseconds(event.startMillis)
                    .toLocalDateTime(if (event.allDay) TimeZone.UTC else zone).date
                val timeText = if (event.allDay) {
                    stringResource(R.string.wear_all_day)
                } else {
                    val endEvent = event.copy(startMillis = event.endMillis)
                    "${formatWearEventTime(event, zone)} – ${formatWearEventTime(endEvent, zone)}"
                }
                Text(
                    "${formatWearDay(day)} · $timeText",
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            if (event.location.isNotBlank()) {
                item {
                    Text(
                        event.location,
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
            if (event.calendarName.isNotBlank()) {
                item {
                    Text(
                        event.calendarName,
                        style = MaterialTheme.typography.caption1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
            if (event.description.isNotBlank()) {
                item {
                    Text(
                        event.description,
                        style = MaterialTheme.typography.body2,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
        wearOpenOnPhoneItem(
            onClick = {
                scope.launch {
                    WearLinkBridge.get(context).sendMessage("/calendar/open-on-phone", ByteArray(0))
                }
            },
            icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
        )
        if (event != null) {
            if (confirmingDelete) {
                item {
                    Chip(
                        onClick = { onDeleteEvent(event.eventId) },
                        label = { Text("Confirm delete", maxLines = 1) },
                        icon = { IconDelete(tint = LocalContentColor.current) },
                        colors = ChipDefaults.primaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                }
                item {
                    Chip(
                        onClick = { confirmingDelete = false },
                        label = { Text("Cancel", maxLines = 1) },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                }
            } else {
                wearDeleteItem(
                    label = "Delete event",
                    onClick = { confirmingDelete = true },
                    icon = { IconDelete(tint = LocalContentColor.current) },
                )
            }
        }
    }
}
