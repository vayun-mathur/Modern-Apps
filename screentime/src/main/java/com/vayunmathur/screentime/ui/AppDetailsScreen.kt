package com.vayunmathur.screentime.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBar
import com.vayunmathur.library.ui.appBarScrollBehavior
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.AppDetailsUiState
import com.vayunmathur.screentime.platform.UsagePeriod

/** Per-app drill-down: week/day usage scoped to one app, plus its timer and pause. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailsScreen(
    state: AppDetailsUiState,
    onBack: () -> Unit,
    onSetPeriod: (UsagePeriod) -> Unit,
    onStep: (Boolean) -> Unit,
    onPausedChange: (Boolean) -> Unit,
    onOpenTimerPicker: () -> Unit = {},
) {
    val scrollBehavior = appBarScrollBehavior()
    val title = state.label ?: stringResource(R.string.details_title)

    LazyListScaffold(
        horizontalPadding = 0.dp,
        scrollBehavior = scrollBehavior,
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    Box(
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) { IconBack() }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        state.packageName?.let {
                            AppIconImage(it, Modifier.size(28.dp).clip(CircleShape))
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )
        },
    ) {
        if (state.packageName == null) {
            item {
                SettingsSection {
                    SettingsRow(title = stringResource(R.string.details_no_app))
                }
            }
            return@LazyListScaffold
        }

        item { PeriodToggle(state.period, onSetPeriod) }

        if (state.hasUsageAccess) {
            item { DetailUsageCard(state, onStep) }
        }

        item {
            SettingsSection(title = stringResource(R.string.details_usage)) {
                SettingsRow(
                    title = stringResource(R.string.details_timer),
                    supportingText = state.timerMinutes?.let { formatMinutes(it.toLong()) }
                        ?: stringResource(R.string.timer_none),
                    onClick = onOpenTimerPicker,
                )
            }
        }

        item {
            SettingsSection(title = stringResource(R.string.details_pause_title)) {
                SettingsSwitchRow(
                    title = stringResource(R.string.details_pause_app),
                    supportingText = stringResource(R.string.details_pause_app_hint),
                    checked = state.appPaused,
                    onCheckedChange = onPausedChange,
                )
            }
        }
    }
}

@Composable
private fun DetailUsageCard(state: AppDetailsUiState, onStep: (Boolean) -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.largeIncreased,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.stat_total),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatStat(state.totalMillis),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(12.dp))
            UsageBarChart(
                bars = state.chart,
                averageMillis = state.averageMillis,
                labelEvery = if (state.period == UsagePeriod.Week) 1 else 4,
            )
            Spacer(Modifier.height(8.dp))
            RangeStepper(state.period, state.anchorDate, onStep)
        }
    }
}


