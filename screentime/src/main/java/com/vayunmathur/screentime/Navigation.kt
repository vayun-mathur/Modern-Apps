package com.vayunmathur.screentime

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.screentime.platform.ScreenTimeViewModel
import com.vayunmathur.screentime.platform.UsagePageKey
import com.vayunmathur.screentime.ui.AppDetailsEntry
import com.vayunmathur.screentime.ui.AppTimerPickerEntry
import com.vayunmathur.screentime.ui.DashboardActions
import com.vayunmathur.screentime.ui.DashboardScreen
import com.vayunmathur.screentime.ui.LimitsEntry
import com.vayunmathur.screentime.ui.ScreenTimeLoadingScreen
import com.vayunmathur.screentime.ui.WindDownEntry
import com.vayunmathur.screentime.ui.applyExternalRoute

/** Navigation host for Screen Time: the dashboard and everything it opens. */
@Composable
fun Navigation(
    viewModel: ScreenTimeViewModel,
    initialRoute: Route = Route.Dashboard,
    externalRoute: Route? = null,
    onExternalRouteConsumed: () -> Unit = {},
) {
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.Dashboard },
            extra =
                if (initialRoute == Route.Dashboard || initialRoute == Route.Loading) {
                    emptyList()
                } else {
                    listOf(initialRoute)
                },
        )

    LaunchedEffect(externalRoute) {
        val route = externalRoute ?: return@LaunchedEffect
        applyExternalRoute(backStack, route, hasLoaded)
        onExternalRouteConsumed()
    }

    MainNavigation(backStack) {
        entry<Route.Loading>(metadata = LoadingPage()) {
            val state by viewModel.state.collectAsStateWithLifecycle()
            ScreenTimeLoadingScreen(
                period = state.period,
                onSetPeriod = viewModel::setPeriod,
            )
        }
        entry<Route.Dashboard>(metadata = ListPage()) {
            val state by viewModel.state.collectAsStateWithLifecycle()
            val pages by viewModel.pageHistories.collectAsStateWithLifecycle()
            val selectedPackage = (backStack.backStack.lastOrNull() as? Route.AppDetails)?.packageName
            DashboardScreen(
                state = state,
                actions =
                    DashboardActions(
                        onSetPeriod = viewModel::setPeriod,
                        onSetAnchor = viewModel::setAnchor,
                        onOpenApp = { packageName ->
                            backStack.pushOrReplace(Route.AppDetails(packageName))
                        },
                        historyFor = { date ->
                            pages[UsagePageKey(state.period, date)]
                        },
                        onEnsurePage = { date -> viewModel.ensurePageHistory(state.period, date) },
                        limitsAvailable = state.limitsSupported,
                        onOpenLimits = { backStack.add(Route.Limits) },
                    ),
                selectedPackageName = selectedPackage,
            )
        }
        entry<Route.Limits>(metadata = SiblingPage()) {
            LimitsEntry(viewModel, backStack)
        }
        entry<Route.AppDetails>(metadata = ListDetailPage() + DetailPage()) { route ->
            AppDetailsEntry(viewModel, backStack, route)
        }
        entry<Route.AppTimerPickerDialog>(metadata = DialogPage()) { route ->
            AppTimerPickerEntry(viewModel, backStack, route)
        }
        entry<Route.WindDown>(metadata = DetailPage()) {
            WindDownEntry(viewModel)
        }
    }
}
