package com.vayunmathur.calendar.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.data.WearCalendarStore
import com.vayunmathur.calendar.sync.WearLinkBridge
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.WearListScaffold
import com.vayunmathur.library.wearlink.calendar.WearCalendarEvent
import com.vayunmathur.library.wearlink.wearDeleteItem
import com.vayunmathur.library.wearlink.wearOpenOnPhoneItem
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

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
    val linkState by remember(context) { WearLinkBridge.get(context).state }.collectAsState()
    val phoneConnected = linkState is WearLinkState.Connected
    val uiScope = rememberCoroutineScope()
    var deleteFailed by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    WearEventContent(
        event = event,
        phoneConnected = phoneConnected,
        deleteFailed = deleteFailed,
        deleting = deleting,
        zone = TimeZone.currentSystemDefault(),
        is24Hour = DateFormat.is24HourFormat(context),
        onOpenOnPhone = { target ->
            val entityId = target?.let { "${it.eventId}:${it.startMillis}" }.orEmpty()
            WearLinkBridge.openOnPhone(context, entityId)
        },
        onDeleteEvent = { target ->
            if (deleting) return@WearEventContent
            deleting = true
            deleteFailed = false
            // Dispatch on WearLinkBridge's process-wide scope so leaving the screen
            // cannot cancel the conduit send or optimistic store removal.
            val deferred = WearLinkBridge.requestDeleteAsync(context, target.eventId, target.startMillis)
            uiScope.launch {
                val sent = deferred.await()
                deleting = false
                if (sent) {
                    onBack()
                } else {
                    deleteFailed = true
                }
            }
        },
    )
}

/**
 * Stateless event detail behind [WearEventScreen]: the event is a parameter, so
 * Compose previews (src/screenshotTest) render a literal fixture with no store.
 */
@Composable
internal fun WearEventContent(
    event: WearCalendarEvent?,
    onDeleteEvent: (WearCalendarEvent) -> Unit = {},
    onOpenOnPhone: (WearCalendarEvent?) -> Unit = {},
    phoneConnected: Boolean = true,
    deleteFailed: Boolean = false,
    deleting: Boolean = false,
    zone: TimeZone = TimeZone.currentSystemDefault(),
    is24Hour: Boolean = false,
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    LaunchedEffect(phoneConnected, event?.eventId, event?.startMillis) {
        if (!phoneConnected) confirmingDelete = false
    }
    val allDayLabel = stringResource(R.string.wear_all_day)
    val cancelLabel = stringResource(R.string.cancel)
    val deleteEventLabel = stringResource(R.string.wear_delete_event)
    val confirmDeleteLabel = stringResource(R.string.wear_confirm_delete)
    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)

    WearListScaffold(
        title = stringResource(R.string.app_name),
        state = listState,
    ) {
        if (event == null) {
            item {
                Text(
                    stringResource(R.string.wear_event_removed),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            item {
                Text(
                    event.title.ifBlank { stringResource(R.string.no_title) },
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
            item {
                Text(
                    formatWearEventDetailSchedule(
                        event = event,
                        zone = zone,
                        is24Hour = is24Hour,
                        allDayLabel = allDayLabel,
                    ),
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
        if (phoneConnected) {
            if (deleteFailed) {
                item {
                    Text(
                        stringResource(R.string.wear_delete_failed),
                        style = MaterialTheme.typography.caption2,
                        color = MaterialTheme.colors.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            wearOpenOnPhoneItem(
                onClick = { onOpenOnPhone(event) },
                icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
            )
            if (event != null && event.canModify) {
                if (confirmingDelete) {
                    item {
                        Chip(
                            onClick = { confirmingDelete = false },
                            label = { Text(cancelLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        )
                    }
                    wearDeleteItem(
                        label = confirmDeleteLabel,
                        onClick = {
                            if (!deleting) {
                                confirmingDelete = false
                                onDeleteEvent(event)
                            }
                        },
                        icon = { IconDelete(tint = LocalContentColor.current) },
                    )
                } else {
                    wearDeleteItem(
                        label = deleteEventLabel,
                        onClick = { confirmingDelete = true },
                        icon = { IconDelete(tint = LocalContentColor.current) },
                    )
                }
            }
        } else {
            item {
                Text(
                    stringResource(R.string.wear_phone_disconnected),
                    style = MaterialTheme.typography.caption2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}
