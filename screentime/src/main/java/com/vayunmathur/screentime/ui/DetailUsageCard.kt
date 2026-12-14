package com.vayunmathur.screentime.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.AppDetailsUiState
import com.vayunmathur.screentime.platform.UsageHistoryData
import com.vayunmathur.screentime.platform.UsagePeriod
import java.time.LocalDate

@Composable
internal fun DetailUsageCard(
    state: AppDetailsUiState,
    onSetAnchor: (LocalDate) -> Unit,
    historyFor: (LocalDate) -> UsageHistoryData?,
    onEnsurePage: (LocalDate) -> Unit,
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
            onAnchorSelected = onSetAnchor,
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
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {}
                            .padding(horizontal = 16.dp),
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
                        text = formatStat(pageData?.totalMillis ?: 0L),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
