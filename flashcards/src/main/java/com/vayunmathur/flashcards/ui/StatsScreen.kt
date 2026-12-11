package com.vayunmathur.flashcards.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.flashcards.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.SecondaryTabRow
import com.vayunmathur.library.ui.Tab
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import java.time.LocalDate

/** Statistics for the selected deck. ViewModel-free so previews can render it. */
@Composable
fun StatsScreen(state: StatsUiState, actions: StatsActions) {
    var period by rememberSaveable { mutableIntStateOf(1) }
    val windowDays = when (period) {
        0 -> 7
        1 -> 30
        else -> 365
    }

    AppScaffold(
        title = stringResource(R.string.nav_stats),
        onNavigateBack = { actions.back() },
    ) { paddingValues ->
        DesktopMaxWidthContainer(
            modifier = Modifier.fillMaxSize().padding(paddingValues),
            maxWidth = STATS_MAX_WIDTH,
        ) {
            if (state.totalReviews == 0) {
                Column(Modifier.fillMaxSize()) {
                    DeckFilterChips(state, actions)
                    SummaryRow(state)
                    PeriodTabs(period) { period = it }
                    EmptyState(
                        title = stringResource(R.string.no_reviews),
                        message = stringResource(R.string.no_reviews_hint),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            } else {
                val expandedWindow = isExpandedWidth()
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val useTwoColumn = expandedWindow && maxWidth >= WIDE_STATS_BREAKPOINT
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        DeckFilterChips(state, actions)
                        SummaryRow(state)
                        PeriodTabs(period) { period = it }
                        if (useTwoColumn) {
                            WideStatsCharts(state, windowDays)
                        } else {
                            CompactStatsCharts(state, windowDays)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactStatsCharts(state: StatsUiState, windowDays: Int) {
    ReviewBarChart(
        data = windowedData(state.daily, windowDays),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    )
    ChartSection(stringResource(R.string.stat_heatmap)) {
        ReviewHeatmap(
            days = state.heatmap,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
    }

    ExpandVisibility(visible = state.forecast.any { it.count > 0 }) {
        ChartSection(stringResource(R.string.stat_forecast)) {
            ReviewBarChart(
                data = state.forecast.map {
                    LocalDate.ofEpochDay(it.epochDay).dayOfMonth.toString() to it.count.toDouble()
                },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
        }
    }

    ExpandVisibility(visible = state.retentionBuckets.any { it.second > 0f }) {
        ChartSection(stringResource(R.string.stat_retention_by_interval)) {
            ReviewBarChart(
                data = state.retentionBuckets.map { it.first to (it.second * 100).toDouble() },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
        }
    }
}

@Composable
private fun WideStatsCharts(state: StatsUiState, windowDays: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            ReviewBarChart(
                data = windowedData(state.daily, windowDays),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            ChartSection(stringResource(R.string.stat_heatmap)) {
                ReviewHeatmap(
                    days = state.heatmap,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
    val hasForecast = state.forecast.any { it.count > 0 }
    val hasRetention = state.retentionBuckets.any { it.second > 0f }
    if (hasForecast || hasRetention) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (hasForecast) {
                Column(Modifier.weight(1f)) {
                    ChartSection(stringResource(R.string.stat_forecast)) {
                        ReviewBarChart(
                            data = state.forecast.map {
                                LocalDate.ofEpochDay(it.epochDay).dayOfMonth.toString() to it.count.toDouble()
                            },
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
            }
            if (hasRetention) {
                Column(Modifier.weight(1f)) {
                    ChartSection(stringResource(R.string.stat_retention_by_interval)) {
                        ReviewBarChart(
                            data = state.retentionBuckets.map { it.first to (it.second * 100).toDouble() },
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeckFilterChips(state: StatsUiState, actions: StatsActions) {
    ExpandVisibility(visible = state.deckOptions.size > 1) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.deckOptions.forEach { option ->
                FilterChip(
                    selected = option.id == state.selectedDeckId,
                    onClick = { actions.selectDeck(option.id) },
                    label = { Text(option.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}

@Composable
private fun PeriodTabs(period: Int, onSelect: (Int) -> Unit) {
    SecondaryTabRow(selectedTabIndex = period) {
        PeriodTab(R.string.period_week, 0, period) { onSelect(0) }
        PeriodTab(R.string.period_month, 1, period) { onSelect(1) }
        PeriodTab(R.string.period_year, 2, period) { onSelect(2) }
    }
}

@Composable
private fun ChartSection(title: String, content: @Composable () -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(start = 16.dp, top = 8.dp, end = 16.dp)
            .semantics { heading() },
    )
    content()
}

@Composable
private fun SummaryRow(state: StatsUiState) {
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MetricRing(
            progress = state.retentionPct / 100f,
            label = stringResource(R.string.stat_retention),
            value = "${state.retentionPct}%",
            modifier = Modifier.size(84.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StatLine(stringResource(R.string.stat_reviews), state.totalReviews.toString())
            StatLine(
                stringResource(R.string.stat_streak),
                pluralStringResource(R.plurals.days_value, state.streakDays, state.streakDays),
            )
            StatLine(
                stringResource(R.string.stat_mature),
                "${state.matureCards} / ${state.totalCards}",
            )
        }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PeriodTab(labelRes: Int, index: Int, selected: Int, onClick: () -> Unit) {
    Tab(
        selected = selected == index,
        onClick = onClick,
        text = { Text(stringResource(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}

private fun windowedData(daily: List<DailyStat>, windowDays: Int): List<Pair<String, Double>> {
    val counts = daily.associate { it.epochDay to it.count }
    val today = LocalDate.now().toEpochDay()
    return (0 until windowDays).map { offset ->
        val day = today - (windowDays - 1 - offset)
        val date = LocalDate.ofEpochDay(day)
        date.dayOfMonth.toString() to (counts[day] ?: 0).toDouble()
    }
}

private val STATS_MAX_WIDTH = 1080.dp
private val WIDE_STATS_BREAKPOINT = 680.dp
