package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.data.NutritionData
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.health.ui.components.HealthRow
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DashboardSectionDivider
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.health.platform.displayString
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.round
import kotlin.time.Clock

/** Full per-day nutrition breakdown — heavy content lives here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NutritionDetailsPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel) {
    val initialPage = 999
    val pagerState = rememberPagerState(initialPage = initialPage) { 1000 }
    val tz = TimeZone.currentSystemDefault()
    val today = Clock.System.todayIn(tz)

    val nutrients = nutrientCatalog

    AppScaffold(
        title = stringResource(R.string.nutrition_breakdown),
        backStack = backStack,
    ) { padding ->
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val day = today.minus(initialPage - page, DateTimeUnit.DAY)
            val (dayStart, dayEnd) =
                com.vayunmathur.health.platform.HealthChartData.dayRange(day, tz)

            val loggedMeals by remember(dayStart, dayEnd) {
                viewModel.getAllRecordsInRange(RecordType.Nutrition, dayStart, dayEnd)
            }.collectAsState(emptyList())
            val loggedHydration by remember(dayStart, dayEnd) {
                viewModel.getAllRecordsInRange(RecordType.Hydration, dayStart, dayEnd)
            }.collectAsState(emptyList())
            val nutritionTotals by remember(dayStart, dayEnd) {
                viewModel.sumNutritionInRange(RecordType.Nutrition, dayStart, dayEnd)
            }.collectAsState(NutritionData())
            val hydrationTotal by remember(dayStart, dayEnd) {
                viewModel.sumInRange(RecordType.Hydration, dayStart, dayEnd)
            }.collectAsState(0.0)
            val allLogs = (loggedMeals + loggedHydration).sortedByDescending { it.startTime }
            val otherNutrients =
                nutrients.filter { it.name !in listOf("Protein", "Carbohydrates", "Fat") }
            val breakdownRows =
                otherNutrients.map { it to it.accessor(nutritionTotals) } +
                    (hydrationNutrient to hydrationTotal)

            NutritionBreakdownContent(
                dayLabel = if (day == today) stringResource(R.string.nav_today) else day.displayString(),
                breakdownRows = breakdownRows,
                allLogs = allLogs,
                onDeleteLog = { viewModel.deleteRecord(it) },
                topPadding = 8.dp + padding.calculateTopPadding(),
                bottomPadding = 24.dp + padding.calculateBottomPadding(),
            )
        }
    }
}

/** Stateless per-day nutrition breakdown: logged meals/hydration plus nutrient progress rows. */
@Composable
internal fun NutritionBreakdownContent(
    dayLabel: String,
    breakdownRows: List<Pair<NutrientDV, Double>>,
    allLogs: List<com.vayunmathur.health.data.Record>,
    onDeleteLog: (com.vayunmathur.health.data.Record) -> Unit,
    topPadding: androidx.compose.ui.unit.Dp = 8.dp,
    bottomPadding: androidx.compose.ui.unit.Dp = 24.dp,
) {
    val expanded = isExpandedWidth()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
    ) {
        if (expanded) {
            item {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    val maxWidth = if (allLogs.isNotEmpty()) 1040.dp else DesktopContentMaxWidth
                    Column(
                        modifier = Modifier.widthIn(max = maxWidth).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            text = dayLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        )
                        if (allLogs.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                LoggedNutritionSection(allLogs, onDeleteLog, Modifier.weight(1f))
                                NutrientBreakdownSection(breakdownRows, Modifier.weight(1f))
                            }
                        } else {
                            NutrientBreakdownSection(breakdownRows, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        } else {
            item {
                Text(
                    text = dayLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            if (allLogs.isNotEmpty()) {
                item { LoggedNutritionSection(allLogs, onDeleteLog) }
            }
            item { NutrientBreakdownSection(breakdownRows) }
        }
    }
}

@Composable
private fun LoggedNutritionSection(
    allLogs: List<com.vayunmathur.health.data.Record>,
    onDeleteLog: (com.vayunmathur.health.data.Record) -> Unit,
    modifier: Modifier = Modifier,
) {
    DashboardSection(
        modifier = modifier,
        title = stringResource(R.string.section_logged),
        accentColor = HealthColors.Nutrition,
    ) {
        allLogs.forEachIndexed { idx, log ->
            if (idx > 0) DashboardSectionDivider(insetStart = 16.dp)
            val headline = log.metadata
                ?: if (log.type == RecordType.Hydration) {
                    stringResource(R.string.metric_hydration)
                } else {
                    stringResource(R.string.meal_fallback)
                }
            val supporting = if (log.type == RecordType.Nutrition) {
                "${log.nutritionData?.calories?.round(0)?.toInt() ?: 0} kcal • " +
                    "${log.nutritionData?.protein?.round(1) ?: 0}g P • " +
                    "${log.nutritionData?.carbohydrates?.round(1) ?: 0}g C • " +
                    "${log.nutritionData?.fat?.round(1) ?: 0}g F"
            } else {
                "${log.value.round(2)} L"
            }
            HealthRow(
                headline = headline,
                supporting = supporting,
                trailing = {
                    IconButton(onClick = { onDeleteLog(log) }) {
                        IconDelete(tint = MaterialTheme.colorScheme.error)
                    }
                },
            )
        }
    }
}

@Composable
private fun NutrientBreakdownSection(
    breakdownRows: List<Pair<NutrientDV, Double>>,
    modifier: Modifier = Modifier,
) {
    DashboardSection(
        modifier = modifier,
        title = stringResource(R.string.section_nutrient_breakdown),
        accentColor = HealthColors.Nutrition,
    ) {
        breakdownRows.forEachIndexed { idx, (nutrient, value) ->
            if (idx > 0) DashboardSectionDivider(insetStart = 16.dp)
            NutrientProgressRow(nutrient, value)
        }
    }
}
