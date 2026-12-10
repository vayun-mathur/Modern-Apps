package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconBedtime
import com.vayunmathur.library.ui.IconDirectionsWalk
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFire
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconRain
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Scaffold
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.ui.components.ActivityRingsTrio
import com.vayunmathur.health.ui.components.MetricRow
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.health.platform.MainPageMetrics
import com.vayunmathur.health.platform.TodayActions
import com.vayunmathur.health.platform.TodayUiState
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.library.util.round
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** Binds [HealthViewModel] and the back stack to the stateless [TodayScreen]. */
@Composable
fun TodayPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

    val totals by viewModel.todayTotals.collectAsState()
    val metrics: MainPageMetrics by viewModel.mainPageMetrics.collectAsState()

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
        },
    )
}

