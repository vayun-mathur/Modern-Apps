package com.vayunmathur.clock.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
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
import com.vayunmathur.clock.domain.WATCH_TIMER_PRESETS_MILLIS
import com.vayunmathur.clock.domain.WatchTimer
import com.vayunmathur.clock.domain.formatWatchDuration
import com.vayunmathur.clock.domain.pauseWatchTimer
import com.vayunmathur.clock.domain.resumeOrRestartWatchTimer
import com.vayunmathur.clock.domain.startWatchTimer
import com.vayunmathur.clock.domain.watchTimerRemainingMillis
import com.vayunmathur.clock.platform.WatchTimerScheduler
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.wearlink.WearDeleteButton
import kotlinx.coroutines.delay

/** Round-safe vertical and horizontal inset padding for standalone wear list screens. */
internal val WEAR_DETAIL_LIST_CONTENT_PADDING =
    PaddingValues(top = 32.dp, bottom = 48.dp, start = 10.dp, end = 10.dp)

/**
 * Standalone watch Timer root screen: presets start a real countdown on this
 * watch, armed with its AlarmManager — it rings here even with the phone
 * absent. A timer is only shown running after the scheduler accepted it.
 * Back exits the Timer app cleanly while timers keep running from the
 * persisted store.
 */
@Composable
fun WearTimersScreen(
    store: WearClockStore,
    contentPadding: PaddingValues = WEAR_DETAIL_LIST_CONTENT_PADDING,
) {
    val persisted by store.state.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var elapsedNow by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var note by remember { mutableStateOf<String?>(null) }
    val scheduleFailedText = stringResource(R.string.wear_timer_schedule_failed)
    val hasRunningTimer = persisted.timers.any { it.running && !it.finished }

    LaunchedEffect(lifecycleOwner, hasRunningTimer) {
        nowMillis = System.currentTimeMillis()
        elapsedNow = SystemClock.elapsedRealtime()
        if (!hasRunningTimer) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                nowMillis = System.currentTimeMillis()
                elapsedNow = SystemClock.elapsedRealtime()
                delay(250)
            }
        }
    }

    val listState = rememberTransformingLazyColumnState()
    Scaffold(timeText = { TimeText() }) {
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item(key = "header-timers") {
                Text(
                    stringResource(R.string.wear_timers),
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .semantics { heading() },
                )
            }
            note?.let { text ->
                item(key = "note-timers") {
                    Text(
                        text,
                        style = MaterialTheme.typography.body2,
                        textAlign = TextAlign.Center,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            // Emit each timer's status Chip and its red Delete button as separate
            // TransformingLazyColumn items — Wear Compose 1.7 discards sibling
            // Placeables within a single item slot.
            persisted.timers.forEach { timer ->
                val remainingMillis = watchTimerRemainingMillis(timer, nowMillis, elapsedNow)
                val isFinished = timer.finished || remainingMillis <= 0L
                item(key = "timer-${timer.id}") {
                    WearTimerStatusChip(
                        timer = timer,
                        remainingMillis = remainingMillis,
                        isFinished = isFinished,
                        onPause = {
                            WatchTimerScheduler.cancel(context, timer.id)
                            store.upsertTimer(
                                pauseWatchTimer(
                                    timer,
                                    System.currentTimeMillis(),
                                    SystemClock.elapsedRealtime(),
                                ),
                            )
                        },
                        onResumeOrRestart = {
                            val started =
                                resumeOrRestartWatchTimer(
                                    timer,
                                    System.currentTimeMillis(),
                                    SystemClock.elapsedRealtime(),
                                )
                            if (WatchTimerScheduler.schedule(context, started)) {
                                store.upsertTimer(started)
                                note = null
                            } else {
                                note = scheduleFailedText
                            }
                        },
                    )
                }
                item(key = "timer-del-${timer.id}") {
                    WearDeleteButton(
                        label = stringResource(R.string.wear_delete),
                        onClick = {
                            WatchTimerScheduler.cancel(context, timer.id)
                            store.removeTimer(timer.id)
                        },
                        icon = { IconDelete(tint = LocalContentColor.current) },
                    )
                }
            }
            item(key = "header-presets") {
                Text(
                    stringResource(R.string.wear_timer_presets),
                    style = MaterialTheme.typography.caption1,
                    textAlign = TextAlign.Center,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .semantics { heading() },
                )
            }
            items(WATCH_TIMER_PRESETS_MILLIS, key = { "preset-$it" }) { preset ->
                Chip(
                    onClick = {
                        val maxExistingId =
                            store.state.value.timers
                                .maxOfOrNull { it.id } ?: 0L
                        val id = maxOf(System.nanoTime() / 1_000_000L, maxExistingId + 1L)
                        val timer =
                            startWatchTimer(
                                WatchTimer(
                                    id = id,
                                    label = formatWatchDuration(preset),
                                    totalMillis = preset,
                                    remainingMillis = preset,
                                ),
                                System.currentTimeMillis(),
                                SystemClock.elapsedRealtime(),
                            )
                        if (WatchTimerScheduler.schedule(context, timer)) {
                            store.upsertTimer(timer)
                            note = null
                        } else {
                            note = scheduleFailedText
                        }
                    },
                    label = { Text(formatWatchDuration(preset), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
        }
    }
}

/** One timer's live remainder and pause / resume / restart control. */
@Composable
private fun WearTimerStatusChip(
    timer: WatchTimer,
    remainingMillis: Long,
    isFinished: Boolean,
    onPause: () -> Unit,
    onResumeOrRestart: () -> Unit,
) {
    val status =
        when {
            isFinished -> stringResource(R.string.wear_timer_finished)
            timer.running -> formatWatchDuration(remainingMillis)
            else -> "${formatWatchDuration(remainingMillis)} · ${stringResource(R.string.wear_paused)}"
        }
    val actionLabel =
        when {
            isFinished -> stringResource(R.string.wear_restart)
            timer.running -> stringResource(R.string.wear_pause)
            else -> stringResource(R.string.wear_resume)
        }
    Chip(
        onClick = if (timer.running && !isFinished) onPause else onResumeOrRestart,
        label = { Text(status, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = { Text(actionLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = ChipDefaults.secondaryChipColors(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    )
}
