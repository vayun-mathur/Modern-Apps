package com.vayunmathur.parentalcontrols.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.Route
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.domain.PinGateTarget
import com.vayunmathur.parentalcontrols.platform.SupervisionViewModel
import com.vayunmathur.parentalcontrols.ui.dialogs.DailyLimitPickerDialog

/** Metadata pairing a control/PIN route with the dashboard's list-detail two-pane strategy. */
internal fun detailPaneMetadata(): Map<String, Any> = ListDetailPage() + DetailPage()

/** Maps the current top route back to the dashboard row that owns it (for two-pane selection). */
internal fun dashboardSelectionFor(route: Route?): Route? =
    when (route) {
        Route.DailyLimit, Route.DailyLimitPickerDialog -> Route.DailyLimit
        Route.AppLimits, Route.Bedtime, Route.Downtime, Route.SchoolTime, Route.WebFilters, Route.PinSetup -> route
        is Route.PinGate ->
            when (route.target) {
                PinGateTarget.ManagePin -> Route.PinSetup
                PinGateTarget.Controls -> null
                else -> route.target.editorRoute()
            }
        Route.Loading, Route.Dashboard, null -> null
    }

/** The dashboard destination and the gated destinations it opens. */
internal fun EntryProviderScope<Route>.dashboardEntry(
    viewModel: SupervisionViewModel,
    pin: ParentPin,
    backStack: NavBackStack<Route>,
    pinVerified: MutableState<Boolean>,
    pendingControls: MutableState<Boolean?>,
    pendingAfterSetup: MutableState<PinGateTarget?>,
) {
    entry<Route.Dashboard>(
        metadata =
            ListPage(
                detailPlaceholder = {
                    val state by viewModel.state.collectAsStateWithLifecycle()
                    ParentalControlsDetailPlaceholder(controlsEnabled = state.controlsEnabled)
                },
            ),
    ) {
        val state by viewModel.state.collectAsStateWithLifecycle()
        val selectedRoute = dashboardSelectionFor(backStack.backStack.lastOrNull())
        DashboardScreen(
            state = state,
            selectedRoute = selectedRoute,
            actions =
                DashboardActions(
                    onSetControls = { desired ->
                        if (!pin.isSet()) {
                            // Store the desired value before setup, exactly as the
                            // PIN-set branch stores it before the gate: setup hands
                            // over to the Controls gate, which applies it on verify.
                            pendingControls.value = desired
                            requestSetup(backStack, pendingAfterSetup, PinGateTarget.Controls)
                        } else {
                            pendingControls.value = desired
                            pushOrReplaceDetail(backStack, Route.PinGate(PinGateTarget.Controls))
                        }
                    },
                    onOpenDailyLimit = {
                        requestGated(backStack, pin, pinVerified, pendingAfterSetup, PinGateTarget.DailyLimit)
                    },
                    onOpenAppLimits = {
                        requestGated(backStack, pin, pinVerified, pendingAfterSetup, PinGateTarget.AppLimits)
                    },
                    onOpenBedtime = {
                        requestGated(backStack, pin, pinVerified, pendingAfterSetup, PinGateTarget.Bedtime)
                    },
                    onOpenDowntime = {
                        requestGated(backStack, pin, pinVerified, pendingAfterSetup, PinGateTarget.Downtime)
                    },
                    onOpenSchoolTime = {
                        requestGated(backStack, pin, pinVerified, pendingAfterSetup, PinGateTarget.SchoolTime)
                    },
                    onOpenWebFilters = {
                        requestGated(backStack, pin, pinVerified, pendingAfterSetup, PinGateTarget.WebFilters)
                    },
                    onOpenPin = {
                        if (!pin.isSet()) {
                            requestSetup(backStack, pendingAfterSetup, null)
                        } else {
                            pushOrReplaceDetail(backStack, Route.PinGate(PinGateTarget.ManagePin))
                        }
                    },
                ),
        )
    }
}

/** Every PIN-gated editor destination; each re-checks verification first. */
internal fun EntryProviderScope<Route>.gatedEntries(
    viewModel: SupervisionViewModel,
    pinVerified: MutableState<Boolean>,
    backStack: NavBackStack<Route>,
) {
    entry<Route.DailyLimit>(metadata = detailPaneMetadata()) {
        GateRedirect(pinVerified.value, backStack, PinGateTarget.DailyLimit)
        if (pinVerified.value) DailyLimitEntry(viewModel, backStack)
    }
    entry<Route.DailyLimitPickerDialog>(metadata = DialogPage()) {
        if (!pinVerified.value) {
            LaunchedEffect(Unit) {
                if (backStack.backStack.lastOrNull() == Route.DailyLimitPickerDialog) {
                    backStack.pop()
                }
            }
        } else {
            val state by viewModel.state.collectAsStateWithLifecycle()
            DailyLimitPickerDialog(
                onPick = {
                    if (pinVerified.value) viewModel.setDeviceDailyLimit(it)
                    backStack.pop()
                },
                onDismiss = { backStack.pop() },
                currentMinutes = state.dailyLimitMinutes,
            )
        }
    }
    entry<Route.AppLimits>(metadata = detailPaneMetadata()) {
        GateRedirect(pinVerified.value, backStack, PinGateTarget.AppLimits)
        if (pinVerified.value) AppLimitsEntry(viewModel)
    }
    entry<Route.Bedtime>(metadata = detailPaneMetadata()) {
        GateRedirect(pinVerified.value, backStack, PinGateTarget.Bedtime)
        if (pinVerified.value) BedtimeEntry(viewModel)
    }
    entry<Route.Downtime>(metadata = detailPaneMetadata()) {
        GateRedirect(pinVerified.value, backStack, PinGateTarget.Downtime)
        if (pinVerified.value) DowntimeEntry(viewModel)
    }
    entry<Route.SchoolTime>(metadata = detailPaneMetadata()) {
        GateRedirect(pinVerified.value, backStack, PinGateTarget.SchoolTime)
        if (pinVerified.value) SchoolTimeEntry(viewModel)
    }
    entry<Route.WebFilters>(metadata = detailPaneMetadata()) {
        GateRedirect(pinVerified.value, backStack, PinGateTarget.WebFilters)
        if (pinVerified.value) {
            val state by viewModel.state.collectAsStateWithLifecycle()
            WebContentFiltersScreen(enforcementAvailable = state.enforcementAvailable)
        }
    }
}

/** The verified daily-limit editor. */
@Composable
internal fun DailyLimitEntry(
    viewModel: SupervisionViewModel,
    backStack: NavBackStack<Route>,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DailyLimitScreen(
        currentMinutes = state.dailyLimitMinutes,
        actions =
            DailyLimitActions(
                onLimitChange = viewModel::setDeviceDailyLimit,
                onOpenPicker = { backStack.add(Route.DailyLimitPickerDialog) },
            ),
    )
}

/** The verified per-app limits editor. */
@Composable
internal fun AppLimitsEntry(viewModel: SupervisionViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AppLimitsScreen(
        state = state,
        actions = AppLimitsActions(onLimitChange = viewModel::setDailyLimit),
    )
}

/** The verified bedtime editor. */
@Composable
internal fun BedtimeEntry(viewModel: SupervisionViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BedtimeScreen(
        state = state,
        actions =
            BedtimeActions(
                onEnabledChange = viewModel::setScheduleEnabled,
                onStartChange = viewModel::setStart,
                onEndChange = viewModel::setEnd,
                onToggleDay = viewModel::toggleDay,
                onAppBedtimeChange = viewModel::setBedtimeBlocked,
            ),
    )
}

/** The verified downtime schedule editor. */
@Composable
internal fun DowntimeEntry(viewModel: SupervisionViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    WindowScheduleScreen(
        title = stringResource(R.string.downtime_title),
        enableLabel = stringResource(R.string.downtime_enable),
        enableHint = stringResource(R.string.downtime_enable_hint),
        startLabel = stringResource(R.string.schedule_start),
        endLabel = stringResource(R.string.schedule_end),
        daysLabel = stringResource(R.string.schedule_days),
        appsLabel = stringResource(R.string.downtime_apps),
        dayInitials = stringResource(R.string.bedtime_day_initials),
        enabled = state.downtime.enabled,
        startMinute = state.downtime.startMinute,
        endMinute = state.downtime.endMinute,
        daysMask = state.downtime.daysMask,
        apps = state.apps,
        loading = state.loading,
        actions =
            WindowScheduleActions(
                onEnabledChange = viewModel::setDowntimeEnabled,
                onStartChange = viewModel::setDowntimeStart,
                onEndChange = viewModel::setDowntimeEnd,
                onToggleDay = viewModel::toggleDowntimeDay,
                onAppAllowChange = viewModel::setAllowedInDowntime,
            ),
    )
}

/** The verified school-time schedule editor. */
@Composable
internal fun SchoolTimeEntry(viewModel: SupervisionViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    WindowScheduleScreen(
        title = stringResource(R.string.school_title),
        enableLabel = stringResource(R.string.school_enable),
        enableHint = stringResource(R.string.school_enable_hint),
        startLabel = stringResource(R.string.schedule_start),
        endLabel = stringResource(R.string.schedule_end),
        daysLabel = stringResource(R.string.schedule_days),
        appsLabel = stringResource(R.string.school_apps),
        dayInitials = stringResource(R.string.bedtime_day_initials),
        enabled = state.schoolTime.enabled,
        startMinute = state.schoolTime.startMinute,
        endMinute = state.schoolTime.endMinute,
        daysMask = state.schoolTime.daysMask,
        apps = state.apps,
        loading = state.loading,
        actions =
            WindowScheduleActions(
                onEnabledChange = viewModel::setSchoolTimeEnabled,
                onStartChange = viewModel::setSchoolTimeStart,
                onEndChange = viewModel::setSchoolTimeEnd,
                onToggleDay = viewModel::toggleSchoolTimeDay,
                onAppAllowChange = viewModel::setAllowedInDowntime,
            ),
    )
}
