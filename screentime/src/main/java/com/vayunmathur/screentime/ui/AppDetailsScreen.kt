package com.vayunmathur.screentime.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.TopAppBarScrollBehavior
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.AppDetailsUiState
import com.vayunmathur.screentime.platform.UsageHistoryData
import com.vayunmathur.screentime.platform.UsagePeriod
import java.time.LocalDate

private val WIDE_DETAILS_MIN_WIDTH = 720.dp
private val WIDE_DETAILS_MAX_WIDTH = 1040.dp

/** Per-app drill-down: week/day usage scoped to one app, plus its timer and pause. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailsScreen(
    state: AppDetailsUiState,
    onBack: () -> Unit,
    onSetPeriod: (UsagePeriod) -> Unit,
    onSetAnchor: (LocalDate) -> Unit = {},
    onPausedChange: (Boolean) -> Unit,
    onOpenTimerPicker: () -> Unit = {},
    historyFor: (LocalDate) -> UsageHistoryData? = { null },
    onEnsurePage: (LocalDate) -> Unit = {},
) {
    val scrollBehavior = appBarScrollBehavior()
    val title = state.label ?: stringResource(R.string.details_title)

    if (!isExpandedWidth()) {
        LazyListScaffold(
            horizontalPadding = 0.dp,
            scrollBehavior = scrollBehavior,
            bottomBar = { PeriodBottomBar(state.period, onSetPeriod) },
            topBar = {
                AppDetailsTopBar(
                    title = title,
                    packageName = state.packageName,
                    scrollBehavior = scrollBehavior,
                    onBack = onBack,
                )
            },
        ) {
            singleColumnDetailsItems(
                state = state,
                onSetAnchor = onSetAnchor,
                historyFor = historyFor,
                onEnsurePage = onEnsurePage,
                onPausedChange = onPausedChange,
                onOpenTimerPicker = onOpenTimerPicker,
            )
        }
        return
    }

    AppScaffold(
        bottomBar = { PeriodBottomBar(state.period, onSetPeriod) },
        topBar = {
            AppDetailsTopBar(
                title = title,
                packageName = state.packageName,
                scrollBehavior = scrollBehavior,
                onBack = onBack,
            )
        },
    ) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (state.packageName != null && maxWidth >= WIDE_DETAILS_MIN_WIDTH) {
                WideAppDetailsContent(
                    state = state,
                    onSetAnchor = onSetAnchor,
                    historyFor = historyFor,
                    onEnsurePage = onEnsurePage,
                    onPausedChange = onPausedChange,
                    onOpenTimerPicker = onOpenTimerPicker,
                    contentPadding = pad,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = pad,
                ) {
                    singleColumnDetailsItems(
                        state = state,
                        onSetAnchor = onSetAnchor,
                        historyFor = historyFor,
                        onEnsurePage = onEnsurePage,
                        onPausedChange = onPausedChange,
                        onOpenTimerPicker = onOpenTimerPicker,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppDetailsTopBar(
    title: String,
    packageName: String?,
    scrollBehavior: TopAppBarScrollBehavior,
    onBack: () -> Unit,
) {
    TopAppBar(
        scrollBehavior = scrollBehavior,
        navigationIcon = {
            Box(
                modifier =
                    Modifier
                        .padding(start = 4.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) { IconBack() }
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                packageName?.let {
                    AppIconImage(it, Modifier.size(28.dp).clip(CircleShape))
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
            }
        },
    )
}

@Composable
private fun WideAppDetailsContent(
    state: AppDetailsUiState,
    onSetAnchor: (LocalDate) -> Unit,
    historyFor: (LocalDate) -> UsageHistoryData?,
    onEnsurePage: (LocalDate) -> Unit,
    onPausedChange: (Boolean) -> Unit,
    onOpenTimerPicker: () -> Unit,
    contentPadding: PaddingValues,
) {
    val dir = LocalLayoutDirection.current
    val startPad = contentPadding.calculateStartPadding(dir)
    val endPad = contentPadding.calculateEndPadding(dir)
    val topPad = contentPadding.calculateTopPadding()
    val bottomPad = contentPadding.calculateBottomPadding()

    DesktopMaxWidthContainer(maxWidth = WIDE_DETAILS_MAX_WIDTH) {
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
                        .weight(0.54f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(top = topPad + 4.dp, bottom = bottomPad + 16.dp),
            ) {
                if (state.hasUsageAccess) {
                    DetailUsageCard(state, onSetAnchor, historyFor, onEnsurePage)
                }
            }
            Column(
                modifier =
                    Modifier
                        .weight(0.46f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(top = topPad + 8.dp, bottom = bottomPad + 16.dp),
            ) {
                DetailControlsSections(
                    state = state,
                    onOpenTimerPicker = onOpenTimerPicker,
                    onPausedChange = onPausedChange,
                )
            }
        }
    }
}

private fun LazyListScope.singleColumnDetailsItems(
    state: AppDetailsUiState,
    onSetAnchor: (LocalDate) -> Unit,
    historyFor: (LocalDate) -> UsageHistoryData?,
    onEnsurePage: (LocalDate) -> Unit,
    onPausedChange: (Boolean) -> Unit,
    onOpenTimerPicker: () -> Unit,
) {
    if (state.packageName == null) {
        item {
            SettingsSection {
                SettingsRow(title = stringResource(R.string.details_no_app))
            }
        }
        return
    }

    if (state.hasUsageAccess) {
        item { DetailUsageCard(state, onSetAnchor, historyFor, onEnsurePage) }
    }

    item {
        DetailControlsSections(
            state = state,
            onOpenTimerPicker = onOpenTimerPicker,
            onPausedChange = onPausedChange,
        )
    }
}

@Composable
private fun DetailControlsSections(
    state: AppDetailsUiState,
    onOpenTimerPicker: () -> Unit,
    onPausedChange: (Boolean) -> Unit,
) {
    SettingsSection(title = stringResource(R.string.details_usage)) {
        SettingsRow(
            title = stringResource(R.string.details_timer),
            supportingText =
                state.timerMinutes?.let { formatMinutes(it.toLong()) }
                    ?: stringResource(R.string.timer_none),
            onClick = onOpenTimerPicker,
        )
    }
    SettingsSection(title = stringResource(R.string.details_pause_title)) {
        SettingsSwitchRow(
            title = stringResource(R.string.details_pause_app),
            supportingText = stringResource(R.string.details_pause_app_hint),
            checked = state.appPaused,
            onCheckedChange = onPausedChange,
        )
    }
}
