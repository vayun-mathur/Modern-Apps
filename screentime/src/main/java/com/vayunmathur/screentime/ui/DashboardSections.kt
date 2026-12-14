package com.vayunmathur.screentime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SettingsRow
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.ScreenTimeUiState
import com.vayunmathur.screentime.platform.TimedApp
import com.vayunmathur.screentime.platform.UsageHistoryData
import com.vayunmathur.screentime.platform.UsagePeriod
import java.time.LocalDate

@Composable
internal fun NoAccessSection(openUsageAccess: () -> Unit) {
    SettingsSection {
        SettingsRow(
            title = stringResource(R.string.dashboard_no_access_title),
            supportingText = stringResource(R.string.dashboard_no_access_hint),
            onClick = { openUsageAccess() },
        )
        SettingsRow(
            title = stringResource(R.string.dashboard_no_access_action),
            onClick = { openUsageAccess() },
        )
    }
}

@Composable
internal fun UsageCard(
    state: ScreenTimeUiState,
    historyFor: (LocalDate) -> UsageHistoryData?,
    onEnsurePage: (LocalDate) -> Unit,
    onAnchorSelected: (LocalDate) -> Unit,
) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.largeIncreased,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        UsageDatePager(
            period = state.period,
            anchorDate = state.anchorDate,
            historyFor = historyFor,
            onEnsurePage = onEnsurePage,
            onAnchorSelected = onAnchorSelected,
        ) { date, data ->
            val pageData =
                data
                    ?: if (isSameRange(state.period, date, state.anchorDate)) {
                        UsageHistoryData(
                            bars = state.chart,
                            totalMillis = state.totalMillis,
                            averageMillis = state.averageMillis,
                        )
                    } else {
                        null
                    }
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    StatColumn(
                        label = stringResource(R.string.stat_total),
                        value = formatStat(pageData?.totalMillis ?: 0L),
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(48.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                    StatColumn(
                        label =
                            if (state.period == UsagePeriod.Week) {
                                stringResource(R.string.stat_daily_average)
                            } else {
                                stringResource(R.string.stat_hourly_average)
                            },
                        value = formatStat(pageData?.averageMillis ?: 0L),
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(12.dp))
                UsageBarChart(
                    bars = pageData?.bars ?: emptyList(),
                    averageMillis = pageData?.averageMillis ?: 0L,
                    labelEvery = if (state.period == UsagePeriod.Week) 1 else 4,
                )
                Spacer(Modifier.height(8.dp))
                RangeLabel(state.period, date)
            }
        }
    }
}

@Composable
private fun StatColumn(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun AppUsageRow(
    app: TimedApp,
    topUsed: Long,
    paused: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val fraction = if (topUsed > 0L) app.usedMillis.toFloat() / topUsed.toFloat() else 0f
    val statusParts =
        buildList {
            if (paused) add(stringResource(R.string.dashboard_app_paused))
            app.timer?.let {
                add(stringResource(R.string.dashboard_app_timer, formatMinutes(it.dailyLimitMinutes.toLong())))
            }
        }
    val openDetailsLabel = stringResource(R.string.a11y_open_app_details)
    val rowModifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .then(
                if (selected) {
                    Modifier
                        .padding(horizontal = 8.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                } else {
                    Modifier
                },
            ).semantics { this.selected = selected }
            .clickable(onClickLabel = openDetailsLabel, onClick = onClick)
            .padding(horizontal = if (selected) 8.dp else 16.dp, vertical = 10.dp)
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconImage(
            packageName = app.packageName,
            modifier = Modifier.size(40.dp).clip(CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatStat(app.usedMillis),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            if (statusParts.isNotEmpty()) {
                Text(
                    text = statusParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            UsageProgressBar(fraction)
        }
    }
}

@Composable
private fun UsageProgressBar(fraction: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}
