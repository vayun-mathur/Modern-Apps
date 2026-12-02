package com.vayunmathur.parentalcontrols.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.ui.dialogs.formatDailyLimit

/** Actions the device-wide daily-limit screen can take. */
data class DailyLimitActions(
    val onLimitChange: (Int?) -> Unit,
    /** Pushes the budget picker dialog route. */
    val onOpenPicker: () -> Unit = {},
)

/**
 * The device-wide daily screen-time budget.
 *
 * One row, one picker dialog route: when the budget is spent, everything except calls locks until midnight
 * (per-app caps keep working underneath). Same fixed choices as per-app limits, plus No limit.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyLimitScreen(currentMinutes: Int?, actions: DailyLimitActions) {
    LazyListScaffold(
        title = stringResource(R.string.daily_title),
        horizontalPadding = 0.dp,
    ) {
        item {
            SettingsSection {
                SettingsRow(
                    title = stringResource(R.string.daily_explainer),
                    supportingText = stringResource(R.string.daily_explainer_hint),
                )
                SettingsRow(
                    title = stringResource(R.string.daily_budget),
                    supportingText = currentMinutes?.let { formatDailyLimit(it) }
                        ?: stringResource(R.string.limits_none),
                    onClick = actions.onOpenPicker,
                )
            }
        }
    }


}

