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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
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
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.vayunmathur.clock.R
import com.vayunmathur.clock.data.WearClockStore
import com.vayunmathur.clock.domain.WatchStopwatch
import com.vayunmathur.clock.domain.formatWatchStopwatch
import com.vayunmathur.clock.domain.pauseWatchStopwatch
import com.vayunmathur.clock.domain.startWatchStopwatch
import com.vayunmathur.clock.domain.watchStopwatchElapsedMillis
import com.vayunmathur.library.wearlink.WearCurvedTitle
import kotlinx.coroutines.delay

/**
 * Standalone watch Stopwatch root screen: dual-base elapsed, laps, persisted
 * across process death. Back exits the Stopwatch app cleanly while the
 * stopwatch keeps its persisted state.
 */
@Composable
fun WearStopwatchScreen(
    store: WearClockStore,
    contentPadding: PaddingValues = WEAR_DETAIL_LIST_CONTENT_PADDING,
) {
    val persisted by store.state.collectAsState()
    val stopwatch = persisted.stopwatch
    val lifecycleOwner = LocalLifecycleOwner.current
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var elapsedNow by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(lifecycleOwner, stopwatch.running) {
        nowMillis = System.currentTimeMillis()
        elapsedNow = SystemClock.elapsedRealtime()
        if (!stopwatch.running) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                nowMillis = System.currentTimeMillis()
                elapsedNow = SystemClock.elapsedRealtime()
                delay(100)
            }
        }
    }
    val elapsed = watchStopwatchElapsedMillis(stopwatch, nowMillis, elapsedNow)
    WearStopwatchContent(
        stopwatch = stopwatch,
        elapsed = elapsed,
        contentPadding = contentPadding,
        onToggle = {
            val wall = System.currentTimeMillis()
            val mono = SystemClock.elapsedRealtime()
            store.setStopwatch(
                if (stopwatch.running) {
                    pauseWatchStopwatch(stopwatch, wall, mono)
                } else {
                    startWatchStopwatch(stopwatch, wall, mono)
                },
            )
        },
        onLap = {
            val liveElapsed =
                watchStopwatchElapsedMillis(
                    stopwatch,
                    System.currentTimeMillis(),
                    SystemClock.elapsedRealtime(),
                )
            store.setStopwatch(stopwatch.copy(lapsMillis = stopwatch.lapsMillis + liveElapsed))
        },
        onReset = { store.setStopwatch(WatchStopwatch()) },
    )
}

@Composable
internal fun WearStopwatchContent(
    stopwatch: WatchStopwatch,
    elapsed: Long,
    contentPadding: PaddingValues = WEAR_DETAIL_LIST_CONTENT_PADDING,
    onToggle: () -> Unit,
    onLap: () -> Unit,
    onReset: () -> Unit,
) {
    val listState = rememberTransformingLazyColumnState()
    Scaffold(timeText = { WearCurvedTitle(title = stringResource(R.string.wear_stopwatch)) }) {
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item {
                Text(
                    formatWatchStopwatch(elapsed),
                    style = MaterialTheme.typography.display2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
            item {
                Chip(
                    onClick = onToggle,
                    label = {
                        Text(
                            stringResource(
                                if (stopwatch.running) R.string.wear_pause else R.string.wear_start,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }
            if (stopwatch.running) {
                item {
                    Chip(
                        onClick = onLap,
                        label = {
                            Text(
                                stringResource(R.string.wear_lap),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                }
            }
            if (elapsed > 0 || stopwatch.lapsMillis.isNotEmpty()) {
                item {
                    Chip(
                        onClick = onReset,
                        label = {
                            Text(
                                stringResource(R.string.wear_reset),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                }
            }
            items(
                stopwatch.lapsMillis.indices
                    .reversed()
                    .toList(),
                key = { it },
            ) { index ->
                val lap = stopwatch.lapsMillis[index]
                val formattedLap = formatWatchStopwatch(lap)
                val lapDesc = stringResource(R.string.cd_wear_lap_row, index + 1, formattedLap)
                Text(
                    formattedLap,
                    style = MaterialTheme.typography.body2,
                    textAlign = TextAlign.Center,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                            .semantics { contentDescription = lapDesc },
                )
            }
        }
    }
}
