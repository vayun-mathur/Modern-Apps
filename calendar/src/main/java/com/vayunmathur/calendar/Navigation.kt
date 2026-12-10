package com.vayunmathur.calendar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.ui.dialogEntries
import com.vayunmathur.calendar.ui.mainEntries
import com.vayunmathur.calendar.ui.settingsDialogEntries
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberNavBackStack

@Composable
fun Navigation(viewModel: CalendarViewModel, initialRoute: Route?, onImportClear: () -> Unit = {}) {
    val backStack = rememberNavBackStack(listOfNotNull(Route.Calendar, initialRoute))
    // Land on settings when opened from the system App Info page.
    backStack.OpenSettingsIfRequested(Route.Settings)
    // Only reset when initialRoute changes after first composition (e.g. onNewIntent or async
    // deep-link/ICS resolution); an unconditional reset on first composition wipes both
    // OpenSettingsIfRequested and any retained back stack across activity recreation.
    var lastHandledRoute by remember { mutableStateOf(initialRoute) }
    LaunchedEffect(initialRoute) {
        if (initialRoute == lastHandledRoute) return@LaunchedEffect
        lastHandledRoute = initialRoute
        if (initialRoute != null) {
            backStack.reset(Route.Calendar, initialRoute)
        } else {
            backStack.reset(Route.Calendar)
        }
    }

    // Clear import URIs when leaving ImportIcs screen
    LaunchedEffect(backStack.backStack) {
        if (backStack.backStack.lastOrNull() !is Route.Settings.ImportIcs) {
            onImportClear()
        }
    }

    MainNavigation(backStack) {
        mainEntries(viewModel, backStack)
        dialogEntries(backStack)
        settingsDialogEntries(viewModel, backStack)
    }
}
