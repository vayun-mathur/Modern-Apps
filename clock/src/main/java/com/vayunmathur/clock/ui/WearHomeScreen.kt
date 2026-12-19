package com.vayunmathur.clock.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.formatWearAlarmTime
import com.vayunmathur.clock.domain.millisUntilNextMinute
import com.vayunmathur.clock.sync.WearLinkBridge
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.IconMobileArrowRight
import com.vayunmathur.library.wearlink.WearFilledButton
import com.vayunmathur.library.wearlink.clock.WearWorldClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Standalone watch Clock root screen: displays the watch's current local time
 * and date above the synced world-clock list, with an "Open on phone" action
 * to add or manage world clocks on the paired phone. Contains no links to
 * Alarm, Timer, or Stopwatch.
 */
@Composable
fun WearHomeScreen(
    store: WearClockStore,
    contentPadding: PaddingValues = WEAR_DETAIL_LIST_CONTENT_PADDING,
) {
    val persisted by store.state.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val is24Hour = DateFormat.is24HourFormat(context)
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = System.currentTimeMillis()
                nowMillis = now
                delay(millisUntilNextMinute(now) + 50L)
            }
        }
    }
    WearHomeContent(
        nowMillis = nowMillis,
        worldClocks = persisted.snapshot.worldClocks,
        is24Hour = is24Hour,
        contentPadding = contentPadding,
        onOpenOnPhone = {
            scope.launch {
                WearLinkBridge
                    .get(context)
                    .sendMessage("/clock/open-on-phone", ByteArray(0))
            }
        },
    )
}

/**
 * Stateless clock + world-clock body behind [WearHomeScreen]: the instant and
 * world-clock list are parameters so Compose previews (src/screenshotTest)
 * render deterministic fixtures.
 */
@Composable
internal fun WearHomeContent(
    nowMillis: Long,
    worldClocks: List<WearWorldClock> = emptyList(),
    is24Hour: Boolean = false,
    contentPadding: PaddingValues = WEAR_DETAIL_LIST_CONTENT_PADDING,
    onOpenOnPhone: () -> Unit = {},
) {
    val local =
        remember(nowMillis) {
            Instant
                .fromEpochMilliseconds(nowMillis)
                .toLocalDateTime(TimeZone.currentSystemDefault())
        }
    val listState = rememberTransformingLazyColumnState()
    Scaffold(timeText = { TimeText() }) {
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item(key = "local-time") {
                Text(
                    formatWearAlarmTime(local.hour, local.minute, is24Hour),
                    style = MaterialTheme.typography.display1,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
            item(key = "local-date") {
                Text(
                    DateString.dateWeekdayNoYear(local.date),
                    style = MaterialTheme.typography.caption1,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
            item(key = "world-header") {
                Text(
                    stringResource(R.string.wear_world_clock),
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .semantics { heading() },
                )
            }
            if (worldClocks.isEmpty()) {
                item(key = "world-empty") {
                    Text(
                        stringResource(R.string.wear_world_empty),
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            } else {
                itemsIndexed(
                    worldClocks,
                    key = { index, clock -> "$index:${clock.city}" },
                ) { _, clock ->
                    WearWorldClockRow(clock, nowMillis, is24Hour)
                }
            }
            item(key = "open-on-phone") {
                WearFilledButton(
                    label = stringResource(R.string.wear_open_on_phone),
                    onClick = onOpenOnPhone,
                    icon = { IconMobileArrowRight(tint = LocalContentColor.current) },
                )
            }
        }
    }
}

/** One city row: its current time in its own timezone. */
@Composable
private fun WearWorldClockRow(
    clock: WearWorldClock,
    nowMillis: Long,
    is24Hour: Boolean,
) {
    val zone =
        remember(clock.timezoneId) {
            runCatching { TimeZone.of(clock.timezoneId) }.getOrDefault(TimeZone.currentSystemDefault())
        }
    val local =
        remember(nowMillis, zone) {
            Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
        }
    Chip(
        onClick = {},
        enabled = false,
        label = { Text(clock.city, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = {
            Text(
                formatWearAlarmTime(local.hour, local.minute, is24Hour),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        colors = ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    )
}
