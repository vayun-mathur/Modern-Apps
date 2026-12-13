package com.vayunmathur.clock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.clock.R
import com.vayunmathur.clock.Route
import com.vayunmathur.clock.platform.AlarmActions
import com.vayunmathur.clock.platform.AlarmUiState
import com.vayunmathur.clock.ui.components.AlarmCard
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack

/**
 * The alarm list, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmScreen(
    backStack: NavBackStack<Route>,
    state: AlarmUiState,
    actions: AlarmActions,
    initialExpandedAlarmId: Long? = null,
    isLoading: Boolean = false,
) {
    val alarms = state.alarms
    val showLoading = isLoading && alarms.isEmpty()
    val expanded = isExpandedWidth()
    val settingsLabel = stringResource(R.string.alarm_settings)
    val setAlarmLabel = stringResource(R.string.set_an_alarm)
    LazyListScaffold(
        actions = {
            IconButton(
                onClick = { backStack.add(Route.AlarmSettings) },
                modifier = Modifier.semantics { onClick(label = settingsLabel, action = null) },
            ) { IconSettings() }
        },
        floatingActionButton = {
            if (alarms.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { backStack.add(Route.NewAlarmDialog()) },
                    modifier = Modifier.semantics { onClick(label = setAlarmLabel, action = null) },
                ) {
                    IconAdd()
                }
            }
        },
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        isRefreshing = showLoading,
        refreshEnabled = false,
    ) {
        if (alarms.isEmpty()) {
            if (!showLoading) {
                item {
                    Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                        Button(onClick = { backStack.add(Route.NewAlarmDialog()) }) {
                            IconAdd()
                            Spacer(Modifier.width(8.dp))
                            Text(setAlarmLabel)
                        }
                    }
                }
            }
        } else if (expanded && alarms.size > 1) {
            items(alarms.chunked(2), key = { row -> row.first().id }) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    row.forEach { alarm ->
                        Box(modifier = Modifier.weight(1f)) {
                            AlarmCard(
                                backStack = backStack,
                                alarm = alarm,
                                is24Hour = state.is24Hour,
                                actions = actions,
                                initialExpanded = alarm.id == initialExpandedAlarmId,
                            )
                        }
                    }
                    if (row.size == 1) {
                        Box(modifier = Modifier.weight(1f)) {}
                    }
                }
            }
        } else {
            items(alarms, key = { it.id }) { alarm ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val cardModifier =
                        if (expanded) {
                            Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()
                        } else {
                            Modifier.fillMaxWidth()
                        }
                    Box(cardModifier) {
                        AlarmCard(
                            backStack = backStack,
                            alarm = alarm,
                            is24Hour = state.is24Hour,
                            actions = actions,
                            initialExpanded = alarm.id == initialExpandedAlarmId,
                        )
                    }
                }
            }
        }
    }
}
