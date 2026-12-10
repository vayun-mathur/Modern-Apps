package com.vayunmathur.calendar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.calendar.platform.CalendarViewModel
import com.vayunmathur.calendar.ui.dialogEntries
import com.vayunmathur.calendar.ui.mainEntries
import com.vayunmathur.calendar.ui.settingsDialogEntries
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.OpenSettingsIfRequested
import com.vayunmathur.library.util.rememberLoadingNavBackStack

@Composable
fun Navigation(viewModel: CalendarViewModel, initialRoute: Route?, onImportClear: () -> Unit = {}) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Calendar },
            extra = listOfNotNull(initialRoute?.takeUnless { it is Route.Loading }),
        )
    // Land on settings when opened from the system App Info page.
    backStack.OpenSettingsIfRequested(Route.Settings)
    // Only reset when initialRoute changes after first composition (e.g. onNewIntent or async
    // deep-link/ICS resolution); an unconditional reset on first composition wipes both
    // OpenSettingsIfRequested and any retained back stack across activity recreation.
    var lastHandledRoute by remember { mutableStateOf(initialRoute) }
    LaunchedEffect(initialRoute) {
        if (initialRoute == lastHandledRoute) return@LaunchedEffect
        lastHandledRoute = initialRoute
        val root = if (hasLoaded) Route.Calendar else Route.Loading
        if (initialRoute != null && initialRoute !is Route.Loading) {
            backStack.reset(root, initialRoute)
        } else {
            backStack.reset(root)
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
