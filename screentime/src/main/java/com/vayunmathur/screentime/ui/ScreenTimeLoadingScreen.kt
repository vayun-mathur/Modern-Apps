package com.vayunmathur.screentime.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.UsagePeriod

/**
 * Startup loading screen for `Route.Loading`: keeps the Screen Time top app
 * bar, Week/Day bottom navigation bar, and scaffold refresh indicator visible
 * while initial usage stats, installed apps, and Room rules load, omitting the
 * usage card, app rows, and empty/no-access states.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenTimeLoadingScreen(
    period: UsagePeriod,
    onSetPeriod: (UsagePeriod) -> Unit,
) {
    if (!isExpandedWidth()) {
        LazyListScaffold(
            title = stringResource(R.string.app_name),
            horizontalPadding = 0.dp,
            isRefreshing = true,
            refreshEnabled = false,
            bottomBar = { PeriodBottomBar(period, onSetPeriod) },
        ) {}
        return
    }

    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
        bottomBar = { PeriodBottomBar(period, onSetPeriod) },
    ) { pad ->
        DesktopMaxWidthContainer {
            Column(Modifier.fillMaxSize().padding(pad)) {}
        }
    }
}
