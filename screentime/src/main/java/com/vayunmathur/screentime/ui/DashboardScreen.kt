package com.vayunmathur.screentime.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.ScreenTimeUiState
import com.vayunmathur.screentime.platform.UsageHistoryData
import com.vayunmathur.screentime.platform.UsagePeriod
import java.time.LocalDate

private val WIDE_DASHBOARD_MIN_WIDTH = 720.dp
private val WIDE_DASHBOARD_MAX_WIDTH = 1120.dp

/** Actions the dashboard can take. */
data class DashboardActions(
    val onSetPeriod: (UsagePeriod) -> Unit,
    val onSetAnchor: (LocalDate) -> Unit,
    val onOpenApp: (String) -> Unit,
    val historyFor: (LocalDate) -> UsageHistoryData? = { null },
    val onEnsurePage: (LocalDate) -> Unit = {},
    /** True on MAOS installs, where the Limits bottom-bar tab is shown. */
    val limitsAvailable: Boolean = false,
    val onOpenLimits: () -> Unit = {},
)

/** The week/day usage chart plus a most-used-first app list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: ScreenTimeUiState,
    actions: DashboardActions,
    selectedPackageName: String? = null,
) {
    val context = LocalContext.current
    val unavailableMessage = stringResource(R.string.dashboard_no_access_unavailable)
    val openUsageAccess = {
        // Some images ship a Settings build with no usage-access activity;
        // ExternalIntents surfaces a clear message instead of crashing.
        ExternalIntents.launch(
            context = context,
            intent =
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            failureMessage = unavailableMessage,
        )
        Unit
    }
    val topUsed = remember(state.apps) { state.apps.maxOfOrNull { it.usedMillis } ?: 0L }

    if (!isExpandedWidth()) {
        LazyListScaffold(
            title = stringResource(R.string.app_name),
            horizontalPadding = 0.dp,
            isRefreshing = state.loading,
            bottomBar = {
                PeriodBottomBar(
                    period = state.period,
                    onSetPeriod = actions.onSetPeriod,
                    onOpenLimits = if (actions.limitsAvailable) actions.onOpenLimits else null,
                )
            },
        ) {
            singleColumnDashboardItems(
                state = state,
                actions = actions,
                topUsed = topUsed,
                selectedPackageName = selectedPackageName,
                openUsageAccess = openUsageAccess,
            )
        }
        return
    }

    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = state.loading,
        bottomBar = {
            PeriodBottomBar(
                period = state.period,
                onSetPeriod = actions.onSetPeriod,
                onOpenLimits = if (actions.limitsAvailable) actions.onOpenLimits else null,
            )
        },
    ) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth >= WIDE_DASHBOARD_MIN_WIDTH) {
                WideDashboardContent(
                    state = state,
                    actions = actions,
                    topUsed = topUsed,
                    selectedPackageName = selectedPackageName,
                    openUsageAccess = openUsageAccess,
                    contentPadding = pad,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = pad,
                ) {
                    singleColumnDashboardItems(
                        state = state,
                        actions = actions,
                        topUsed = topUsed,
                        selectedPackageName = selectedPackageName,
                        openUsageAccess = openUsageAccess,
                    )
                }
            }
        }
    }
}

@Composable
private fun WideDashboardContent(
    state: ScreenTimeUiState,
    actions: DashboardActions,
    topUsed: Long,
    selectedPackageName: String?,
    openUsageAccess: () -> Unit,
    contentPadding: PaddingValues,
) {
    val dir = LocalLayoutDirection.current
    val startPad = contentPadding.calculateStartPadding(dir)
    val endPad = contentPadding.calculateEndPadding(dir)
    val topPad = contentPadding.calculateTopPadding()
    val bottomPad = contentPadding.calculateBottomPadding()

    DesktopMaxWidthContainer(maxWidth = WIDE_DASHBOARD_MAX_WIDTH) {
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(start = startPad + 16.dp, end = endPad + 16.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(
                modifier =
                    Modifier
                        .weight(0.46f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(top = topPad + 4.dp, bottom = bottomPad + 16.dp),
            ) {
                if (state.hasUsageAccess) {
                    UsageCard(state, actions.historyFor, actions.onEnsurePage, actions.onSetAnchor)
                } else if (!state.loading) {
                    NoAccessSection(openUsageAccess)
                }
            }
            LazyColumn(
                modifier = Modifier.weight(0.54f).fillMaxHeight(),
                contentPadding = PaddingValues(top = topPad + 8.dp, bottom = bottomPad + 16.dp),
            ) {
                dashboardAppListItems(
                    state = state,
                    topUsed = topUsed,
                    selectedPackageName = selectedPackageName,
                    onOpenApp = actions.onOpenApp,
                    includeNoAccess = false,
                    openUsageAccess = openUsageAccess,
                )
            }
        }
    }
}

private fun LazyListScope.singleColumnDashboardItems(
    state: ScreenTimeUiState,
    actions: DashboardActions,
    topUsed: Long,
    selectedPackageName: String?,
    openUsageAccess: () -> Unit,
) {
    if (state.hasUsageAccess) {
        item { UsageCard(state, actions.historyFor, actions.onEnsurePage, actions.onSetAnchor) }
    }
    dashboardAppListItems(
        state = state,
        topUsed = topUsed,
        selectedPackageName = selectedPackageName,
        onOpenApp = actions.onOpenApp,
        includeNoAccess = true,
        openUsageAccess = openUsageAccess,
    )
}

private fun LazyListScope.dashboardAppListItems(
    state: ScreenTimeUiState,
    topUsed: Long,
    selectedPackageName: String?,
    onOpenApp: (String) -> Unit,
    includeNoAccess: Boolean,
    openUsageAccess: () -> Unit,
) {
    when {
        state.loading -> {
            // First load: empty list under the scaffold refresh indicator, no premature empty/no-access state.
        }
        !state.hasUsageAccess ->
            if (includeNoAccess) {
                item { NoAccessSection(openUsageAccess) }
            }
        state.apps.isEmpty() ->
            item {
                SettingsSection {
                    if (!state.installedLoaded) {
                        SettingsRow(
                            title = stringResource(R.string.dashboard_no_apps_title),
                            supportingText = stringResource(R.string.dashboard_no_apps_hint),
                        )
                    } else {
                        SettingsRow(
                            title = stringResource(R.string.dashboard_no_usage_title),
                            supportingText = stringResource(R.string.dashboard_no_usage_hint),
                        )
                    }
                }
            }
    }

    items(state.apps.size, key = { state.apps[it].packageName }) { index ->
        val app = state.apps[index]
        val paused = app.packageName in state.paused.pausedPackages
        AppUsageRow(
            app = app,
            topUsed = topUsed,
            paused = paused,
            selected = app.packageName == selectedPackageName,
            onClick = { onOpenApp(app.packageName) },
        )
    }
}
