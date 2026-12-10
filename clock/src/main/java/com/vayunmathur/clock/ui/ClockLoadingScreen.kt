package com.vayunmathur.clock.ui

import androidx.compose.runtime.Composable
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
    LazyListScaffold(
        actions = {
            IconButton(onClick = onOpenSettings) { IconSettings() }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddAlarm) { IconAdd() }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
