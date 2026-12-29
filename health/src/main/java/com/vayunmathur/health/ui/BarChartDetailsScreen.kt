package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.platform.HealthChartData
import com.vayunmathur.health.platform.MetricDetailsActions
import com.vayunmathur.health.platform.MetricDetailsUiState
import com.vayunmathur.health.platform.displayString
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconArrowForward
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SecondaryTabRow
import com.vayunmathur.library.ui.Tab
import com.vayunmathur.library.ui.TabRowDefaults
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedMonthNames
import com.vayunmathur.library.util.round
import com.vayunmathur.library.util.sharedText
import com.vayunmathur.library.util.toStringCommas
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import java.util.Locale

private val LocalDateSaver: Saver<LocalDate, Long> =
    Saver(
        save = { it.toEpochDays() },
        restore = { LocalDate.fromEpochDays(it) },
    )

private val CHART_EXPANDED_MAX_WIDTH = 1120.dp

/**
 * The per-metric chart screen, with no dependency on the ViewModel or the back stack so it
 * can be rendered from a `@Preview` — see `src/screenshotTest`, which is where the store
 * listing images come from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BarChartDetailsScreen(
    state: MetricDetailsUiState,
    actions: MetricDetailsActions,
    initialTab: Int = if (state.config == HealthMetricConfig.HEART_RATE) 0 else 1,
    initialAnchorDate: LocalDate = state.today,
    locale: Locale = HealthChartData.localeFrom(LocalConfiguration.current),
) {
    val config = state.config
    val dataState = state.data
    val expanded = isExpandedWidth()

    var selectedTab by rememberSaveable(config) { mutableIntStateOf(initialTab) }
    val tabs =
        listOf(
            stringResource(R.string.tab_day),
            stringResource(R.string.tab_week),
            stringResource(R.string.tab_month),
            stringResource(R.string.tab_year),
        )

    var anchorDate by rememberSaveable(config, stateSaver = LocalDateSaver) {
        mutableStateOf(initialAnchorDate)
    }

    val dateUnit =
        when (selectedTab) {
            0 -> DateTimeUnit.DAY
            1 -> DateTimeUnit.WEEK
            2 -> DateTimeUnit.MONTH
            else -> DateTimeUnit.YEAR
        }

    LaunchedEffect(selectedTab, anchorDate, config, locale) {
        actions.loadBarChartData(config, anchorDate, selectedTab)
    }

    AppScaffold(
        isRefreshing = !state.hasLoaded,
        title = {
            Text(
                stringResource(config.titleRes),
                modifier = Modifier.sharedText("health-metric-label-${config.name}"),
            )
        },
        onNavigateBack = { actions.navigateUp() },
    ) { padding ->
        Column(modifier = Modifier.padding(top = padding.calculateTopPadding()).fillMaxSize()) {
            if (config != HealthMetricConfig.HEART_RATE) {
                val accent = colorFor(config)
                SecondaryTabRow(
                    selectedTabIndex = selectedTab,
                    divider = {},
                    indicator = {
                        TabRowDefaults.SecondaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(selectedTab),
                            color = accent,
                        )
                    },
                ) {
                    tabs.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            selectedContentColor = accent,
                            text = {
                                Text(
                                    title,
                                    fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }

            if (expanded) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Row(
                        modifier = Modifier.widthIn(max = CHART_EXPANDED_MAX_WIDTH).fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        ChartSummaryPane(
                            state = state,
                            selectedTab = selectedTab,
                            anchorDate = anchorDate,
                            dateUnit = dateUnit,
                            locale = locale,
                            onAnchorDateChange = { anchorDate = it },
                            modifier = Modifier.weight(1.2f).padding(horizontal = 16.dp, vertical = 16.dp),
                        )
                        MetricHistoryList(
                            items = dataState.historyItems,
                            contentPadding =
                                PaddingValues(
                                    top = 16.dp,
                                    end = padding.calculateRightPadding(LayoutDirection.Ltr),
                                    bottom = 24.dp + padding.calculateBottomPadding(),
                                ),
                            modifier = Modifier.weight(1f).fillMaxSize(),
                        )
                    }
                }
            } else {
                ChartSummaryPane(
                    state = state,
                    selectedTab = selectedTab,
                    anchorDate = anchorDate,
                    dateUnit = dateUnit,
                    locale = locale,
                    onAnchorDateChange = { anchorDate = it },
                    modifier = Modifier.padding(horizontal = 16.dp).padding(top = 16.dp),
                )
                MetricHistoryList(
                    items = dataState.historyItems,
                    contentPadding =
                        PaddingValues(
                            start = 0.dp,
                            end = padding.calculateRightPadding(LayoutDirection.Ltr),
                            bottom = 24.dp + padding.calculateBottomPadding(),
                        ),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ChartSummaryPane(
    state: MetricDetailsUiState,
    selectedTab: Int,
    anchorDate: LocalDate,
    dateUnit: DateTimeUnit.DateBased,
    locale: Locale,
    onAnchorDateChange: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val config = state.config
    val dataState = state.data
    val prevPeriodLabel = stringResource(R.string.a11y_previous_period)
    val nextPeriodLabel = stringResource(R.string.a11y_next_period)

    Column(modifier = modifier) {
        val headerLabel =
            when (selectedTab) {
                0 -> anchorDate.displayString(locale)
                1 -> {
                    val start = HealthChartData.startOfWeek(anchorDate, locale)
                    val end = start.plus(HealthChartData.DAYS_PER_WEEK - 1, DateTimeUnit.DAY)
                    stringResource(R.string.date_range, start.displayString(locale), end.displayString(locale))
                }
                2 ->
                    stringResource(
                        R.string.month_year_format,
                        localizedMonthNames(DateNameStyle.FULL, locale)[anchorDate.month.number - 1],
                        anchorDate.year,
                    )
                else -> anchorDate.year.toString()
            }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            IconButton(
                onClick = { onAnchorDateChange(anchorDate.minus(1, dateUnit)) },
                modifier = Modifier.semantics { contentDescription = prevPeriodLabel },
            ) { IconBack() }

            Text(
                headerLabel,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .weight(1f, fill = false)
                        .widthIn(min = 140.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                textAlign = TextAlign.Center,
            )

            val nextDate = HealthChartData.nextPeriodAnchor(anchorDate, selectedTab, state.today, locale)
            IconButton(
                onClick = { if (nextDate != null) onAnchorDateChange(nextDate) },
                enabled = nextDate != null,
                modifier = Modifier.semantics { contentDescription = nextPeriodLabel },
            ) { IconArrowForward() }
        }

        Spacer(Modifier.height(16.dp))

        val hasData = dataState.chartData.any { it.second != null }
        val chartGoalValue =
            if (config.isLineChart) {
                config.dailyGoal
            } else {
                when (selectedTab) {
                    0 -> config.dailyGoal / 24.0
                    3 -> config.dailyGoal * 30.0
                    else -> config.dailyGoal
                }
            }

        if (hasData) {
            ChartHeader(
                config = config,
                avgString =
                    run {
                        val formatVal = { v: Double ->
                            if (config.useDecimals) v.round(1).toString() else v.toLong().toStringCommas()
                        }
                        when {
                            config == HealthMetricConfig.HEART_RATE ->
                                stringResource(
                                    R.string.dash_value_format,
                                    formatVal(dataState.primaryRange?.start ?: 0.0),
                                    formatVal(dataState.primaryRange?.endInclusive ?: 0.0),
                                )
                            dataState.secondaryAverage != null && config.isDualSeries ->
                                stringResource(
                                    R.string.slash_value_format,
                                    formatVal(dataState.dailyAverage),
                                    formatVal(dataState.secondaryAverage),
                                )
                            else -> formatVal(dataState.dailyAverage)
                        }
                    },
                unitLabel =
                    if (selectedTab != 0 && !config.isLineChart) {
                        stringResource(R.string.unit_per_day_avg_format, config.unit)
                    } else {
                        stringResource(R.string.unit_only_format, config.unit)
                    },
            )
        }

        Spacer(Modifier.height(16.dp))

        if (!hasData && !state.hasLoaded) {
            Box(modifier = Modifier.fillMaxWidth().height(180.dp))
        } else if (!hasData) {
            EmptyState(
                title = stringResource(R.string.no_data_available),
                modifier = Modifier.fillMaxWidth().height(180.dp),
            )
        } else if (config.isLineChart) {
            GenericLineChart(
                data = dataState.chartData,
                secondaryData = dataState.secondaryChartData,
                goalValue = chartGoalValue,
                secondaryGoal = config.secondaryGoal?.let { it * (chartGoalValue / config.dailyGoal) },
                lineColor = colorFor(config),
                secondaryLineColor = colorFor(config).copy(alpha = 0.6f),
                goalColor = MaterialTheme.colorScheme.outline,
            )
        } else {
            GenericBarChart(
                data = dataState.chartData.map { it.first to (it.second ?: 0.0) },
                totalBarCount = dataState.totalBarCount,
                goalValue = chartGoalValue,
                barColor = colorFor(config),
                goalColor = MaterialTheme.colorScheme.outline,
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}
