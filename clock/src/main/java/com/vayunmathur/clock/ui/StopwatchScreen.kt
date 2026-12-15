package com.vayunmathur.clock.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.clock.R
import com.vayunmathur.clock.platform.StopwatchActions
import com.vayunmathur.clock.platform.StopwatchUiState
import com.vayunmathur.clock.ui.components.LapRow
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconRestartAlt
import com.vayunmathur.library.ui.IconTimer
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VerticalFloatingToolbar
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import kotlin.time.Duration.Companion.seconds

/** Test tag for the stopwatch's lap/reset toolbar card above the play/pause FAB. */
internal const val STOPWATCH_TOOLBAR_TAG = "stopwatchToolbar"

/**
 * The stopwatch, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StopwatchScreen(
    state: StopwatchUiState,
    actions: StopwatchActions,
) {
    val isRunning = state.isRunning
    val countingTime = state.countingTime
    val lapTimes = state.lapTimes
    val lapSplits by remember(lapTimes) {
        derivedStateOf {
            lapTimes.mapIndexed { index, totalTimeAtLap ->
                if (index == 0) totalTimeAtLap else totalTimeAtLap - lapTimes[index - 1]
            }
        }
    }
    val expanded = isExpandedWidth()
    val sideBySide = expanded || isCompactHeight()
    val playPauseActionLabel =
        stringResource(
            if (isRunning) R.string.cd_pause_stopwatch else R.string.cd_start_stopwatch,
        )
    val lapActionLabel = stringResource(R.string.cd_record_lap)
    val resetActionLabel = stringResource(R.string.cd_reset_stopwatch)

    LazyListScaffold(
        floatingActionButton = {
            val hasToolbarActions = isRunning || countingTime > 0.seconds
            val playPauseButton: @Composable () -> Unit = {
                FloatingActionButton(
                    onClick = { actions.toggleStopwatch() },
                    modifier =
                        Modifier.semantics {
                            contentDescription = playPauseActionLabel
                            onClick(label = playPauseActionLabel, action = null)
                        },
                ) {
                    if (isRunning) IconPause() else IconPlay()
                }
            }
            if (hasToolbarActions) {
                VerticalFloatingToolbar(
                    modifier = Modifier.testTag(STOPWATCH_TOOLBAR_TAG),
                    floatingActionButton = playPauseButton,
                ) {
                    if (isRunning) {
                        IconButton(
                            onClick = { actions.addLap() },
                            modifier =
                                Modifier.semantics {
                                    contentDescription = lapActionLabel
                                    onClick(label = lapActionLabel, action = null)
                                },
                        ) { IconTimer() }
                    }
                    if (countingTime > 0.seconds) {
                        IconButton(
                            onClick = { actions.resetStopwatch() },
                            modifier =
                                Modifier.semantics {
                                    contentDescription = resetActionLabel
                                    onClick(label = resetActionLabel, action = null)
                                },
                        ) { IconRestartAlt() }
                    }
                }
            } else {
                playPauseButton()
            }
        },
        horizontalPadding = 16.dp,
    ) {
        // On expanded widths or compact-height landscape windows the dial and laps
        // sit side by side in fractional columns; portrait phone stays stacked.
        if (sideBySide) {
            item {
                Row(
                    modifier = Modifier.fillParentMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        StopwatchDial(countingTime = countingTime)
                    }
                    LapsCard(
                        lapTimes = lapTimes,
                        lapSplits = lapSplits,
                        expanded = expanded,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            item {
                Box(Modifier.fillParentMaxWidth(), contentAlignment = Alignment.Center) {
                    StopwatchDial(countingTime = countingTime)
                }
            }

            item {
                LapsCard(lapTimes = lapTimes, lapSplits = lapSplits, expanded = false)
            }
        }
    }
}

@Composable
private fun StopwatchDial(countingTime: kotlin.time.Duration) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val progressColor = MaterialTheme.colorScheme.primary
    val (mainText, csText) =
        countingTime.toComponents { hours, minutes, seconds, nanoseconds ->
            val centiseconds = nanoseconds / 10_000_000
            val main =
                if (hours > 0) {
                    stringResource(R.string.stopwatch_time_format_hms, hours, minutes, seconds)
                } else {
                    stringResource(R.string.stopwatch_time_format, minutes, seconds)
                }
            val cs = stringResource(R.string.duration_ms_format, 0, centiseconds)
            main to cs
        }
    val dialDescription = stringResource(R.string.cd_stopwatch_time, "$mainText $csText")
    Box(
        modifier =
            Modifier
                .padding(vertical = 32.dp)
                .widthIn(max = 320.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .semantics(mergeDescendants = true) { contentDescription = dialDescription },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(color = trackColor, style = Stroke(width = 8f))
        }
        val sweepAngle = ((countingTime.inWholeMilliseconds % 60000) / 60000f) * 360f
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawArc(
                color = progressColor,
                startAngle = -90f,
                sweepAngle = sweepAngle,
                useCenter = false,
                style = Stroke(width = 12f, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = mainText,
                maxLines = 1,
                style =
                    MaterialTheme.typography.displayLarge.copy(
                        fontSize = 84.sp,
                        fontWeight = FontWeight.Normal,
                    ),
            )
            Text(
                text = csText,
                maxLines = 1,
                style =
                    MaterialTheme.typography.headlineMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Light,
                    ),
            )
        }
    }
}

@Composable
private fun LapsCard(
    lapTimes: List<kotlin.time.Duration>,
    lapSplits: List<kotlin.time.Duration>,
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    val maxLength = remember(lapSplits) { lapSplits.maxOrNull() }
    val minLength = remember(lapSplits) { lapSplits.minOrNull() }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            Row(
                modifier =
                    Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.header_laps),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    stringResource(R.string.header_split),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    stringResource(R.string.header_total),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            HorizontalDivider(Modifier.padding(horizontal = 8.dp))
            LazyColumn(modifier = Modifier.heightIn(max = if (expanded) 480.dp else 240.dp)) {
                itemsIndexed(lapTimes.reversed()) { index, currentTotal ->
                    val lapNumber = lapTimes.size - index
                    val prevTotal = if (lapNumber > 1) lapTimes[lapNumber - 2] else 0.seconds
                    val split = currentTotal - prevTotal
                    LapRow(
                        number = lapNumber,
                        color =
                            when (split) {
                                minLength -> MaterialTheme.colorScheme.tertiary
                                maxLength -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                        split = split,
                        total = currentTotal,
                    )
                }
            }
        }
    }
}
