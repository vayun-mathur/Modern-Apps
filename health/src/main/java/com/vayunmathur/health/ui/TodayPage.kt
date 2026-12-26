package com.vayunmathur.health.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.health.Route
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.health.platform.MainPageMetrics
import com.vayunmathur.health.platform.TodayActions
import com.vayunmathur.health.platform.TodayUiState
import com.vayunmathur.library.util.NavBackStack
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** Binds [HealthViewModel] and the back stack to the stateless [TodayScreen]. */
@Composable
fun TodayPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

    val totals by viewModel.todayTotals.collectAsState()
    val metrics: MainPageMetrics by viewModel.mainPageMetrics.collectAsState()
    val showAllMetrics by viewModel.todayShowAllMetrics.collectAsState()

    LaunchedEffect(today) {
        viewModel.ensureInitialLoad(today)
    }

    TodayScreen(
        state = TodayUiState(
            steps = totals.steps,
            activeCalories = totals.activeCalories,
            mindfulnessMinutes = totals.mindfulnessMinutes,
            distanceKm = totals.distanceKm,
            floors = totals.floors,
            hydrationMl = totals.hydrationMl,
            heartRateMin = totals.heartRateMin,
            heartRateMax = totals.heartRateMax,
            elevationMeters = totals.elevationMeters,
            wheelchairPushes = totals.wheelchairPushes,
            exerciseMinutes = totals.exerciseMinutes,
            metrics = metrics,
            showAllMetrics = showAllMetrics,
        ),
        actions = object : TodayActions {
            override fun openSleepDetails() {
                backStack.add(Route.SleepDetails)
            }

            override fun openExerciseDetails() {
                backStack.add(Route.ExerciseDetails)
            }

            override fun openMetric(config: HealthMetricConfig) {
                backStack.add(Route.BarChartDetails(config))
            }

            override fun setShowAllMetrics(showAll: Boolean) {
                viewModel.setTodayShowAllMetrics(showAll)
            }
        },
    )
}
