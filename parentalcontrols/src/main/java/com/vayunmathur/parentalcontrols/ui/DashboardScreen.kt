package com.vayunmathur.parentalcontrols.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconBedtime
import com.vayunmathur.library.ui.IconBook
import com.vayunmathur.library.ui.IconGlobe
import com.vayunmathur.library.ui.IconHourglass
import com.vayunmathur.library.ui.IconKey
import com.vayunmathur.library.ui.IconSchedule
import com.vayunmathur.library.ui.IconTimer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.Route
import com.vayunmathur.parentalcontrols.platform.SupervisionUiState

/** Actions the parental-controls dashboard can take. */
data class DashboardActions(
    val onSetControls: (Boolean) -> Unit,
    val onOpenDailyLimit: () -> Unit,
    val onOpenAppLimits: () -> Unit,
    val onOpenBedtime: () -> Unit,
    val onOpenDowntime: () -> Unit,
    val onOpenSchoolTime: () -> Unit,
    val onOpenWebFilters: () -> Unit,
    val onOpenPin: () -> Unit,
)

/** The top-level parental-controls page shown from Settings: a master switch over the controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: SupervisionUiState,
    actions: DashboardActions,
    selectedRoute: Route? = null,
) {
    val showSelection = isMediumWidth()
    AppScaffold(
        title = stringResource(R.string.dashboard_title),
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    Surface(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        shape = MaterialTheme.shapes.largeIncreased,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.controls_for_this_phone),
                            checked = state.controlsEnabled,
                            onCheckedChange = actions.onSetControls,
                        )
                    }
                }

                if (!state.enforcementAvailable) {
                    item {
                        SettingsSection {
                            SettingsRow(
                                title = stringResource(R.string.enforcement_unavailable),
                                supportingText = stringResource(R.string.enforcement_unavailable_hint),
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }

                item {
                    DashboardControlsSection(
                        state = state,
                        actions = actions,
                        selectedRoute = selectedRoute,
                        showSelection = showSelection,
                    )
                }

                item {
                    SettingsSection {
                        SettingsRow(
                            title = stringResource(R.string.dashboard_manage_pin),
                            leadingContent = { IconKey() },
                            onClick = actions.onOpenPin,
                            modifier =
                                dashboardRowModifier(
                                    selected = showSelection && selectedRoute == Route.PinSetup,
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardControlsSection(
    state: SupervisionUiState,
    actions: DashboardActions,
    selectedRoute: Route?,
    showSelection: Boolean,
) {
    SettingsSection {
        SettingsRow(
            title = stringResource(R.string.daily_title),
            supportingText = dailyLimitSummary(state),
            leadingContent = { IconTimer() },
            onClick = actions.onOpenDailyLimit,
            modifier = dashboardRowModifier(selected = showSelection && selectedRoute == Route.DailyLimit),
        )
        SettingsRow(
            title = stringResource(R.string.limits_title),
            supportingText = appLimitsSummary(state),
            leadingContent = { IconHourglass() },
            onClick = actions.onOpenAppLimits,
            modifier = dashboardRowModifier(selected = showSelection && selectedRoute == Route.AppLimits),
        )
        SettingsRow(
            title = stringResource(R.string.bedtime_title),
            supportingText = bedtimeSummary(state),
            leadingContent = { IconBedtime() },
            onClick = actions.onOpenBedtime,
            modifier = dashboardRowModifier(selected = showSelection && selectedRoute == Route.Bedtime),
        )
        SettingsRow(
            title = stringResource(R.string.downtime_title),
            supportingText = downtimeSummary(state),
            leadingContent = { IconSchedule() },
            onClick = actions.onOpenDowntime,
            modifier = dashboardRowModifier(selected = showSelection && selectedRoute == Route.Downtime),
        )
        SettingsRow(
            title = stringResource(R.string.school_title),
            supportingText = schoolSummary(state),
            leadingContent = { IconBook() },
            onClick = actions.onOpenSchoolTime,
            modifier = dashboardRowModifier(selected = showSelection && selectedRoute == Route.SchoolTime),
        )
        SettingsRow(
            title = stringResource(R.string.dashboard_web_filters),
            supportingText =
                stringResource(
                    // The filter has no enforcement hook yet (see WebContentFilters):
                    // the row must not claim filtering it does not do.
                    if (state.enforcementAvailable) {
                        R.string.web_filters_not_yet_enforced
                    } else {
                        R.string.web_filters_supervision_only
                    },
                ),
            leadingContent = { IconGlobe() },
            onClick = actions.onOpenWebFilters,
            modifier = dashboardRowModifier(selected = showSelection && selectedRoute == Route.WebFilters),
        )
    }
}

@Composable
private fun dashboardRowModifier(selected: Boolean): Modifier {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    return if (selected) {
        Modifier
            .padding(horizontal = 8.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(bg)
            .semantics { this.selected = true }
    } else {
        Modifier
    }
}

@Composable
private fun dailyLimitSummary(state: SupervisionUiState): String =
    state.dailyLimitMinutes?.let { formatLimit(it.toLong()) }
        ?: stringResource(R.string.summary_not_set)

@Composable
private fun appLimitsSummary(state: SupervisionUiState): String =
    if (state.apps.any { it.rule?.dailyLimitMinutes != null }) {
        stringResource(R.string.summary_app_limits_set)
    } else {
        stringResource(R.string.summary_no_app_limits)
    }

@Composable
private fun bedtimeSummary(state: SupervisionUiState): String =
    if (state.schedule.enabled) {
        "${clock(state.schedule.startMinute)} – ${clock(state.schedule.endMinute)}"
    } else {
        stringResource(R.string.summary_off)
    }

@Composable
private fun schoolSummary(state: SupervisionUiState): String =
    if (state.schoolTime.enabled) {
        "${clock(state.schoolTime.startMinute)} – ${clock(state.schoolTime.endMinute)}"
    } else {
        stringResource(R.string.summary_off)
    }

@Composable
private fun downtimeSummary(state: SupervisionUiState): String =
    if (state.downtime.enabled) {
        "${clock(state.downtime.startMinute)} – ${clock(state.downtime.endMinute)}"
    } else {
        stringResource(R.string.summary_off)
    }

/** 12-hour clock label for a minute-of-day, e.g. 1260 -> "9:00 PM". */
private fun clock(minuteOfDay: Int): String {
    val hour = minuteOfDay / 60
    val minute = minuteOfDay % 60
    val suffix = if (hour < 12) "AM" else "PM"
    val display =
        when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
    return "%d:%02d %s".format(display, minute, suffix)
}

/** Whole-minute limit label: `45 min` or `1 h 30 min`. */
private fun formatLimit(minutes: Long): String =
    if (minutes < 60) {
        "$minutes min"
    } else {
        val hours = minutes / 60
        val rest = minutes % 60
        if (rest == 0L) "$hours h" else "$hours h $rest min"
    }
