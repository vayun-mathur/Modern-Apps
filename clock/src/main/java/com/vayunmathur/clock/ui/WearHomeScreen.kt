package com.vayunmathur.clock.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.clock.R
import com.vayunmathur.clock.domain.formatWearAlarmTime
import com.vayunmathur.clock.domain.millisUntilNextMinute
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * First pager page (the main clock page): the watch's own time plus
 * entry chips. World clock and alarms jump the pager to their swipe
 * pages; timers and stopwatch push their detail routes over the pager.
 */
@Composable
fun WearHomeScreen(
    contentPadding: PaddingValues = PaddingValues(),
    onOpenPage: (WearClockPage) -> Unit,
    onOpenTimers: () -> Unit,
    onOpenStopwatch: () -> Unit,
) {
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
    WearHomeContent(
        nowMillis = nowMillis,
        is24Hour = is24Hour,
        contentPadding = contentPadding,
        onOpenPage = onOpenPage,
        onOpenTimers = onOpenTimers,
        onOpenStopwatch = onOpenStopwatch,
    )
}

/**
 * Stateless home body behind [WearHomeScreen]: the instant is a parameter, so
 * Compose previews (src/screenshotTest) render a fixed, reproducible time.
 * World/alarms chips jump the pager (swiping reaches the same pages);
 * timers/stopwatch chips push their routes.
 */
@Composable
internal fun WearHomeContent(
    nowMillis: Long,
    is24Hour: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(),
    onOpenPage: (WearClockPage) -> Unit,
    onOpenTimers: () -> Unit,
    onOpenStopwatch: () -> Unit,
) {
    val local =
        remember(nowMillis) {
            Instant
                .fromEpochMilliseconds(nowMillis)
                .toLocalDateTime(TimeZone.currentSystemDefault())
        }
    val listState = rememberTransformingLazyColumnState()
    TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
        item {
            Text(
                formatWearAlarmTime(local.hour, local.minute, is24Hour),
                style = MaterialTheme.typography.display1,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        item {
            WearMenuChip(stringResource(R.string.wear_world_clock)) { onOpenPage(WearClockPage.WORLD) }
        }
        item {
            WearMenuChip(stringResource(R.string.wear_alarms)) { onOpenPage(WearClockPage.ALARMS) }
        }
        item {
            WearMenuChip(stringResource(R.string.wear_timers)) { onOpenTimers() }
        }
        item {
            WearMenuChip(stringResource(R.string.wear_stopwatch)) { onOpenStopwatch() }
        }
    }
}

/** One home-menu row: a pager jump or a pushed detail route. */
@Composable
private fun WearMenuChip(
    label: String,
    onClick: () -> Unit,
) {
    Chip(
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    )
}
