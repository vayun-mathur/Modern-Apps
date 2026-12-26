package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.platform.TodayActions
import com.vayunmathur.health.platform.TodayUiState
import com.vayunmathur.health.ui.components.MetricRow
import com.vayunmathur.health.ui.components.TodayFilterToggle
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconBedtime
import com.vayunmathur.library.ui.IconDirectionsWalk
import com.vayunmathur.library.ui.IconFavorite
import com.vayunmathur.library.ui.IconFire
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconRain
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.round
import com.vayunmathur.library.util.sharedText

private val TODAY_EXPANDED_MAX_WIDTH = 1040.dp

private data class TodayMetricRowSpec(
    val visible: Boolean,
    val labelRes: Int,
    val value: String,
    val unitRes: Int,
    val leadingTint: Color,
    val sharedKey: String,
    val leadingIcon: @Composable (Modifier, Color) -> Unit,
    val onClick: () -> Unit,
)

/**
 * The Today screen, with no dependency on the ViewModel or the back stack so it can be
 * rendered from a `@Preview` — see `src/screenshotTest`, which is where the store listing
 * images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(state: TodayUiState, actions: TodayActions) {
    val expanded = isExpandedWidth()
    val showAll = state.showAllMetrics
    val showLastNight = showAll || state.hasSleep
    val showLatestVitals = showAll || state.hasAnyVital
    val showQuickStats = showAll || state.hasAnyQuickStat
    val showEmptyState = !showLastNight && !showLatestVitals && !showQuickStats

    LazyListScaffold(
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (expanded) {
            item {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        modifier = Modifier.widthIn(max = TODAY_EXPANDED_MAX_WIDTH).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TodayFilterBar(showAll = showAll, onSelect = actions::setShowAllMetrics)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ActivityRingsHero(
                                    stepsToday = state.steps,
                                    activeCaloriesToday = state.activeCalories,
                                    mindfulnessToday = state.mindfulnessMinutes,
                                    showAllMetrics = showAll,
                                )
                                if (showQuickStats) {
                                    if (showLastNight) TodayLastNightSection(state, actions)
                                    if (showLatestVitals) TodayLatestVitalsSection(state, actions)
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                when {
                                    showQuickStats -> TodayQuickStatsSection(state, actions)
                                    showEmptyState -> TodayEmptyMetricsState()
                                    else -> {
                                        if (showLastNight) TodayLastNightSection(state, actions)
                                        if (showLatestVitals) TodayLatestVitalsSection(state, actions)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            item { TodayFilterBar(showAll = showAll, onSelect = actions::setShowAllMetrics) }
            item {
                ActivityRingsHero(
                    stepsToday = state.steps,
                    activeCaloriesToday = state.activeCalories,
                    mindfulnessToday = state.mindfulnessMinutes,
                    showAllMetrics = showAll,
                )
            }
            if (showLastNight) item { TodayLastNightSection(state, actions) }
            if (showLatestVitals) item { TodayLatestVitalsSection(state, actions) }
            if (showQuickStats) item { TodayQuickStatsSection(state, actions) }
            if (showEmptyState) item { TodayEmptyMetricsState() }
        }
    }
}

@Composable
private fun TodayFilterBar(
    showAll: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TodayFilterToggle(showAll = showAll, onSelect = onSelect)
    }
}

@Composable
private fun TodayEmptyMetricsState() {
    EmptyState(
        title = stringResource(R.string.today_no_metrics_title),
        message = stringResource(R.string.today_no_metrics_message),
    )
}

@Composable
private fun TodayLastNightSection(state: TodayUiState, actions: TodayActions) {
    DashboardSection(
        title = stringResource(R.string.section_last_night),
        accentColor = HealthColors.Sleep,
    ) {
        val sleepValue = state.metrics.sleepMinutes?.let { formatSleep(it) } ?: "--"
        MetricRow(
            label = stringResource(R.string.metric_sleep),
            value = sleepValue,
            unit = "",
            leadingIcon = { m, c -> IconBedtime(m, c) },
            leadingTint = HealthColors.Sleep,
            labelModifier = Modifier.sharedText("health-metric-label-SLEEP"),
            onClick = { actions.openSleepDetails() },
        )
    }
}

@Composable
private fun TodayLatestVitalsSection(state: TodayUiState, actions: TodayActions) {
    val showAll = state.showAllMetrics
    val heartIcon: @Composable (Modifier, Color) -> Unit = { m, c -> IconFavorite(m, c) }
    val specs = listOf(
        TodayMetricRowSpec(
            visible = showAll || state.hasHeartRate,
            labelRes = R.string.metric_heart_rate,
            value = if (state.heartRateMax > 0L) "${state.heartRateMin}-${state.heartRateMax}" else "--",
            unitRes = R.string.unit_bpm,
            leadingTint = colorFor(RecordType.HeartRate),
            sharedKey = "health-metric-label-HEART_RATE",
            leadingIcon = heartIcon,
            onClick = { actions.openMetric(HealthMetricConfig.HEART_RATE) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasBloodPressure,
            labelRes = R.string.metric_blood_pressure,
            value = state.metrics.bloodPressure?.let { "${it.first.toInt()}/${it.second.toInt()}" } ?: "--",
            unitRes = R.string.label_blood_pressure_unit,
            leadingTint = colorFor(RecordType.BloodPressure),
            sharedKey = "health-metric-label-BLOOD_PRESSURE",
            leadingIcon = heartIcon,
            onClick = { actions.openMetric(HealthMetricConfig.BLOOD_PRESSURE) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasSpo2,
            labelRes = R.string.metric_oxygen_saturation,
            value = state.metrics.spo2?.round(1)?.toString() ?: "--",
            unitRes = R.string.unit_percent,
            leadingTint = colorFor(RecordType.OxygenSaturation),
            sharedKey = "health-metric-label-OXYGEN_SATURATION",
            leadingIcon = heartIcon,
            onClick = { actions.openMetric(HealthMetricConfig.OXYGEN_SATURATION) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasRhr,
            labelRes = R.string.metric_resting_heart_rate,
            value = state.metrics.rhr?.toString() ?: "--",
            unitRes = R.string.unit_bpm,
            leadingTint = colorFor(RecordType.RestingHeartRate),
            sharedKey = "health-metric-label-RESTING_HEART_RATE",
            leadingIcon = heartIcon,
            onClick = { actions.openMetric(HealthMetricConfig.RESTING_HEART_RATE) },
        ),
    )
    TodayMetricSection(
        title = stringResource(R.string.section_latest_vitals),
        accentColor = HealthColors.Vitals,
        specs = specs,
    )
}

@Composable
private fun TodayQuickStatsSection(state: TodayUiState, actions: TodayActions) {
    val showAll = state.showAllMetrics
    val walkIcon: @Composable (Modifier, Color) -> Unit = { m, c -> IconDirectionsWalk(m, c) }
    val locationIcon: @Composable (Modifier, Color) -> Unit = { m, c -> IconLocationOn(m, c) }
    val specs = listOf(
        TodayMetricRowSpec(
            visible = showAll || state.hasSteps,
            labelRes = R.string.metric_steps,
            value = state.steps.toString(),
            unitRes = R.string.metric_steps,
            leadingTint = colorFor(RecordType.Steps),
            sharedKey = "health-metric-label-STEPS",
            leadingIcon = walkIcon,
            onClick = { actions.openMetric(HealthMetricConfig.STEPS) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasActiveCalories,
            labelRes = R.string.label_active,
            value = state.activeCalories.toString(),
            unitRes = R.string.unit_cal,
            leadingTint = colorFor(RecordType.CaloriesActive),
            sharedKey = "health-metric-label-ACTIVE_CALORIES",
            leadingIcon = { m, c -> IconFire(m, c) },
            onClick = { actions.openMetric(HealthMetricConfig.ACTIVE_CALORIES) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasDistance,
            labelRes = R.string.metric_distance,
            value = state.distanceKm.round(2).toString(),
            unitRes = R.string.unit_km,
            leadingTint = colorFor(RecordType.Distance),
            sharedKey = "health-metric-label-DISTANCE",
            leadingIcon = locationIcon,
            onClick = { actions.openMetric(HealthMetricConfig.DISTANCE) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasFloors,
            labelRes = R.string.label_floors,
            value = state.floors.round(1).toString(),
            unitRes = R.string.unit_fl,
            leadingTint = colorFor(RecordType.Floors),
            sharedKey = "health-metric-label-FLOORS",
            leadingIcon = locationIcon,
            onClick = { actions.openMetric(HealthMetricConfig.FLOORS) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasElevation,
            labelRes = R.string.label_elevation,
            value = state.elevationMeters.round(1).toString(),
            unitRes = R.string.unit_m,
            leadingTint = colorFor(RecordType.Elevation),
            sharedKey = "health-metric-label-ELEVATION",
            leadingIcon = locationIcon,
            onClick = { actions.openMetric(HealthMetricConfig.ELEVATION) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasWheelchairPushes,
            labelRes = R.string.metric_wheelchair_pushes,
            value = state.wheelchairPushes.toString(),
            unitRes = R.string.unit_pushes,
            leadingTint = colorFor(RecordType.Wheelchair),
            sharedKey = "health-metric-label-WHEELCHAIR_PUSHES",
            leadingIcon = walkIcon,
            onClick = { actions.openMetric(HealthMetricConfig.WHEELCHAIR_PUSHES) },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasExercise,
            labelRes = R.string.metric_exercise_duration,
            value = state.exerciseMinutes.toString(),
            unitRes = R.string.unit_min,
            leadingTint = colorFor(RecordType.Exercise),
            sharedKey = "health-metric-label-EXERCISE",
            leadingIcon = walkIcon,
            onClick = { actions.openExerciseDetails() },
        ),
        TodayMetricRowSpec(
            visible = showAll || state.hasHydration,
            labelRes = R.string.metric_hydration,
            value = state.hydrationMl.toInt().toString(),
            unitRes = R.string.unit_ml,
            leadingTint = hydrationColor,
            sharedKey = "health-metric-label-HYDRATION",
            leadingIcon = { m, c -> IconRain(m, c) },
            onClick = { actions.openMetric(HealthMetricConfig.HYDRATION) },
        ),
    )
    TodayMetricSection(
        title = stringResource(R.string.section_quick_stats),
        accentColor = HealthColors.Activity,
        specs = specs,
    )
}

@Composable
private fun TodayMetricSection(
    title: String,
    accentColor: Color,
    specs: List<TodayMetricRowSpec>,
) {
    DashboardSection(title = title, accentColor = accentColor) {
        specs.filter { it.visible }.forEachIndexed { index, spec ->
            if (index > 0) DashboardSectionDivider()
            MetricRow(
                label = stringResource(spec.labelRes),
                value = spec.value,
                unit = stringResource(spec.unitRes),
                leadingIcon = spec.leadingIcon,
                leadingTint = spec.leadingTint,
                labelModifier = Modifier.sharedText(spec.sharedKey),
                onClick = spec.onClick,
            )
        }
    }
}
