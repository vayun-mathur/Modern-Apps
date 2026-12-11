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
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.formatWearAlarmTime
import com.vayunmathur.clock.domain.millisUntilNextMinute
import com.vayunmathur.library.wearlink.clock.WearWorldClock
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Pager page: the phone's world-clock list, in each city's own zone. Synced, display-only. */
@Composable
fun WearWorldClockScreen(
    store: WearClockStore,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val persisted by store.state.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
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
    val listState = rememberTransformingLazyColumnState()
    TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
        item {
            Text(
                stringResource(R.string.wear_world_clock),
                style = MaterialTheme.typography.title3,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .semantics { heading() },
            )
        }
        if (persisted.snapshot.worldClocks.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.wear_world_empty),
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        } else {
            itemsIndexed(
                persisted.snapshot.worldClocks,
                key = { index, clock -> "$index:${clock.city}" },
            ) { _, clock ->
                WearWorldClockRow(clock, nowMillis, is24Hour)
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
