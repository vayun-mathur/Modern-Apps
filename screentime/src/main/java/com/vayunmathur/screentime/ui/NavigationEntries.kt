package com.vayunmathur.screentime.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.screentime.Route
import com.vayunmathur.screentime.platform.ScreenTimeViewModel
import com.vayunmathur.screentime.platform.UsagePageKey

/** App-details destination: opens the route's package, then wires its controls. */
@Composable
internal fun AppDetailsEntry(
    viewModel: ScreenTimeViewModel,
    backStack: NavBackStack<Route>,
    route: Route.AppDetails,
) {
    LaunchedEffect(route.packageName) {
        viewModel.openDetail(route.packageName.ifBlank { null })
    }
    val state by viewModel.detailState.collectAsStateWithLifecycle()
    val pages by viewModel.pageHistories.collectAsStateWithLifecycle()
    AppDetailsScreen(
        state = state,
        onBack = { backStack.pop() },
        onSetPeriod = viewModel::setPeriod,
        onSetAnchor = viewModel::setAnchor,
        historyFor = { date ->
            pages[
                UsagePageKey(
                    state.period,
                    date,
                    route.packageName,
                ),
            ]
        },
        onEnsurePage = { date ->
            viewModel.ensurePageHistory(state.period, date, route.packageName)
        },
        onPausedChange = { paused ->
            state.packageName?.let { viewModel.setAppPaused(it, paused) }
        },
        onOpenTimerPicker = {
            state.packageName?.let { backStack.add(Route.AppTimerPickerDialog(it)) }
        },
    )
}

/** Timer-picker dialog destination over the app-details route it was opened from. */
@Composable
internal fun AppTimerPickerEntry(
    viewModel: ScreenTimeViewModel,
    backStack: NavBackStack<Route>,
    route: Route.AppTimerPickerDialog,
) {
    val state by viewModel.detailState.collectAsStateWithLifecycle()
    com.vayunmathur.screentime.ui.dialogs.AppTimerPickerDialog(
        title = state.label ?: route.packageName,
        selectedMinutes = state.timerMinutes,
        onPick = { minutes ->
            viewModel.setTimer(route.packageName, minutes)
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}

/** Wind-down destination and its schedule controls. */
@Composable
internal fun WindDownEntry(viewModel: ScreenTimeViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    WindDownScreen(
        state = state,
        onEnabledChange = { viewModel.setWindDown(enabled = it) },
        onStartChange = { h, m -> viewModel.setWindDown(startMinute = h * 60 + m) },
        onEndChange = { h, m -> viewModel.setWindDown(endMinute = h * 60 + m) },
        onToggleDay = { day ->
            viewModel.setWindDown(daysMask = state.windDown.daysMask xor (1 shl day))
        },
        onGrayscaleChange = { viewModel.setWindDown(grayscale = it) },
        onDndChange = { viewModel.setWindDown(doNotDisturb = it) },
    )
}

/** Routes a validated external [route] onto [backStack] without stacking duplicate details. */
internal fun applyExternalRoute(
    backStack: NavBackStack<Route>,
    route: Route,
    hasLoaded: Boolean,
) {
    val root = if (hasLoaded) Route.Dashboard else Route.Loading
    when (route) {
        Route.Loading -> Unit
        Route.Dashboard -> backStack.reset(root)
        Route.WindDown -> backStack.reset(root, Route.WindDown)
        is Route.AppDetails ->
            when {
                backStack.last() == route -> Unit
                backStack.last() is Route.AppDetails -> backStack.setLast(route)
                else -> backStack.add(route)
            }
        // A dialog destination is never an external entry point.
        is Route.AppTimerPickerDialog -> Unit
    }
}
