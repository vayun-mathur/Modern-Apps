package com.vayunmathur.clock.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.clock.R
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.LazyListScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps the home alarm chrome
 * (settings top-bar action and add-alarm FAB, inside the tabbed bottom
 * navigation host) visible with the scaffold's pull-to-refresh indicator while
 * Room and DataStore emit initial alarms, timers, and world clocks, leaving
 * the content area clean with no empty-state prompt.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClockLoadingScreen(
    onOpenSettings: () -> Unit,
    onAddAlarm: () -> Unit,
) {
    val settingsLabel = stringResource(R.string.alarm_settings)
    val setAlarmLabel = stringResource(R.string.set_an_alarm)
    LazyListScaffold(
        actions = {
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.semantics { onClick(label = settingsLabel, action = null) },
            ) { IconSettings() }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddAlarm,
                modifier = Modifier.semantics { onClick(label = setAlarmLabel, action = null) },
            ) { IconAdd() }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
