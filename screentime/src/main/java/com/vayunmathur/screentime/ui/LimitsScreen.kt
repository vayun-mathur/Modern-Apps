package com.vayunmathur.screentime.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.LimitApp
import com.vayunmathur.screentime.platform.LimitsUiState
import com.vayunmathur.screentime.platform.UsagePeriod
import com.vayunmathur.screentime.ui.dialogs.AppTimerPickerDialog

/**
 * App limits (MAOS only): set a daily limit per app. Reaching it pauses the
 * app immediately — the platform usage observer fires at the limit and the
 * coordinator suspends the package — which is why this tab only exists where
 * [com.vayunmathur.screentime.platform.EnforcementSupport.limitsSupported].
 *
 * The bottom bar keeps Week/Day/Limits together: Week/Day return to the
 * dashboard with that span selected; Limits is the current tab.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LimitsScreen(
    state: LimitsUiState,
    period: UsagePeriod,
    onSetPeriod: (UsagePeriod) -> Unit,
    onSetTimer: (String, Int?) -> Unit,
) {
    var pickerPackage by rememberSaveable { mutableStateOf<String?>(null) }

    LazyListScaffold(
        title = stringResource(R.string.limits_title),
        horizontalPadding = 0.dp,
        isRefreshing = state.loading,
        bottomBar = {
            PeriodBottomBar(
                period = period,
                onSetPeriod = onSetPeriod,
                onOpenLimits = {},
                limitsSelected = true,
            )
        },
    ) {
        item {
            SettingsSection {
                SettingsRow(title = stringResource(R.string.limits_hint))
            }
        }
        if (!state.loading && state.apps.isEmpty()) {
            item {
                SettingsSection {
                    SettingsRow(
                        title = stringResource(R.string.dashboard_no_apps_title),
                        supportingText = stringResource(R.string.dashboard_no_apps_hint),
                    )
                }
            }
        }
        items(state.apps.size, key = { state.apps[it].packageName }) { index ->
            val app = state.apps[index]
            LimitAppRow(
                app = app,
                paused = app.packageName in state.manuallyPaused,
                onClick = { pickerPackage = app.packageName },
            )
        }
    }

    val selected = state.apps.firstOrNull { it.packageName == pickerPackage }
    if (selected != null) {
        AppTimerPickerDialog(
            title = selected.label,
            selectedMinutes = selected.timerMinutes,
            onPick = { minutes ->
                onSetTimer(selected.packageName, minutes)
                pickerPackage = null
            },
            onDismiss = { pickerPackage = null },
        )
    }
}

@Composable
private fun LimitAppRow(
    app: LimitApp,
    paused: Boolean,
    onClick: () -> Unit,
) {
    val usedText =
        if (app.timerMinutes != null) {
            stringResource(
                R.string.limits_used_of,
                formatStat(app.usedTodayMillis),
                formatMinutes(app.timerMinutes.toLong()),
            )
        } else {
            stringResource(R.string.limits_used_today, formatStat(app.usedTodayMillis))
        }
    SettingsRow(
        title = app.label,
        supportingText =
            if (paused) {
                usedText + " · " + stringResource(R.string.dashboard_app_paused)
            } else {
                usedText
            },
        leadingContent = {
            AppIconImage(
                packageName = app.packageName,
                modifier = Modifier.size(40.dp).clip(CircleShape),
            )
        },
        trailingContent = {
            Text(
                text =
                    app.timerMinutes?.let { formatMinutes(it.toLong()) }
                        ?: stringResource(R.string.timer_none),
            )
        },
        onClick = onClick,
    )
}
