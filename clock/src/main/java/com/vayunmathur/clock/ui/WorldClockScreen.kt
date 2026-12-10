package com.vayunmathur.clock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.platform.ClockUiState
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconDragHandle
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ReorderableItem
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedDp
import com.vayunmathur.library.ui.draggableHandle
import com.vayunmathur.library.ui.rememberReorderableLazyListState
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.toLocalDateTime

/**
 * The world-clock list, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldClockScreen(
    backStack: NavBackStack<Route>,
    state: ClockUiState,
    onReorder: (List<String>) -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    var localClocks by remember { mutableStateOf(state.worldClocks) }
    var hasDragged by remember { mutableStateOf(false) }

    val reorderState =
        rememberReorderableLazyListState(listState) { from, to ->
            if (from.index in localClocks.indices && to.index in localClocks.indices) {
                localClocks = localClocks.toMutableList().apply { add(to.index, removeAt(from.index)) }
                hasDragged = true
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
        }

    LaunchedEffect(state.worldClocks) {
        if (!reorderState.isAnyItemDragging) localClocks = state.worldClocks
    }
    LaunchedEffect(reorderState.isAnyItemDragging) {
        if (!reorderState.isAnyItemDragging && hasDragged) {
            onReorder(localClocks.map { it.city })
            hasDragged = false
        }
    }

    LazyListScaffold(floatingActionButton = {
        if (localClocks.isNotEmpty()) {
            FloatingActionButton({
                backStack.add(Route.SelectTimeZonesDialog)
            }) { IconAdd() }
        }
    }, state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (localClocks.isEmpty()) {
            item {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    Button(onClick = { backStack.add(Route.SelectTimeZonesDialog) }) {
                        IconAdd()
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.add_city))
                    }
                }
            }
        } else {
            itemsIndexed(localClocks, key = { _, worldClock -> worldClock.city }) { index, worldClock ->
                val timeHere = state.now().toLocalDateTime(worldClock.zone)
                val is24h = state.is24Hour
                val amPm =
                    if (is24h) {
                        ""
                    } else if (timeHere.time.hour >=
                        12
                    ) {
                        stringResource(R.string.time_pm)
                    } else {
                        stringResource(R.string.time_am)
                    }
                ReorderableItem(
                    reorderState,
                    key = worldClock.city,
                    modifier = Modifier.fillParentMaxWidth().animateItem(),
                ) { isDragging ->
                    val elevation = animatedDp(if (isDragging) 6.dp else 0.dp)
                    Card(Modifier.fillMaxWidth().shadow(elevation, MaterialTheme.shapes.medium)) {
                        ListItem(
                            {
                                Text(
                                    worldClock.city,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        DateString.timeNumeric(timeHere.time, is24h) + amPm,
                                        maxLines = 1,
                                    )
                                    if (localClocks.size > 1) {
                                        // Drag handle demoted from IconButton: not a
                                        // button — draggableHandle owns the gesture.
                                        Box(
                                            modifier =
                                                Modifier.size(48.dp).draggableHandle(
                                                    reorderState,
                                                    key = worldClock.city,
                                                    index = index,
                                                    onDragStarted = {
                                                        haptics.performHapticFeedback(
                                                            HapticFeedbackType.GestureThresholdActivate,
                                                        )
                                                    },
                                                    onDragStopped = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) { IconDragHandle(tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
        }
    }
}
