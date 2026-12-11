package com.vayunmathur.screentime.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.UsagePeriod

/**
 * Startup loading screen for `Route.Loading`: keeps the Screen Time top app
 * bar, Week/Day period selector, and scaffold refresh indicator visible while
 * initial usage stats, installed apps, and Room rules load, omitting the usage
 * card, app rows, and empty/no-access states.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenTimeLoadingScreen(
    period: UsagePeriod,
    onSetPeriod: (UsagePeriod) -> Unit,
) {
    LazyListScaffold(
        title = stringResource(R.string.app_name),
        horizontalPadding = 0.dp,
        isRefreshing = true,
        refreshEnabled = false,
    ) {
        item { PeriodToggle(period, onSetPeriod) }
    }
}
