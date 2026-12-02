package com.vayunmathur.health.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.health.Route
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.health.platform.MainPageMetrics
import com.vayunmathur.library.util.NavBackStack

@Composable
fun BodyPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    val metrics: MainPageMetrics by viewModel.mainPageMetrics.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.loadMainPageMetrics()
    }

    BodyScreen(
        metrics = metrics,
        onMetricClick = { backStack.add(Route.BarChartDetails(it)) },
        onLogClick = { backStack.add(Route.LogBodyMetricDialog(it)) },
    )
}
