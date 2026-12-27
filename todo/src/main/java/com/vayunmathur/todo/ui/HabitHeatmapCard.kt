package com.vayunmathur.todo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedDayOfWeekNames
import com.vayunmathur.library.util.localizedMonthNames
import com.vayunmathur.todo.R
import com.vayunmathur.todo.domain.HabitHeatmap
import com.vayunmathur.todo.domain.Habits
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import java.text.NumberFormat

private val CELL_GAP = 4.dp
private val MIN_CELL_SIZE = 10.dp
private val MAX_CELL_SIZE = 18.dp
private val CELL_CORNER_RADIUS = 3.dp
private val WEEKDAY_COL_WIDTH = 20.dp
private val WEEKDAY_GRID_GAP = 6.dp
private val LEGEND_SWATCH_SIZE = 10.dp
private val TODAY_RING_STROKE = 1.5.dp
private val LABELLED_WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)

private data class HeatmapPalette(
    val future: Color,
    val missed: Color,
    val levels: List<Color>,
    val todayRing: Color,
) {
    fun colorFor(cell: HabitHeatmap.DayCell): Color =
        when (cell.state) {
            HabitHeatmap.CellState.FUTURE -> future
            HabitHeatmap.CellState.MISSED -> missed
            HabitHeatmap.CellState.EMPTY -> levels[0]
            HabitHeatmap.CellState.COMPLETED -> levelColor(cell.level)
        }

    fun levelColor(level: Int): Color = levels[level.coerceIn(0, levels.lastIndex)]
}

/**
 * Material 3 Habit Completion Heatmap card for both the aggregate Habits view
 * and a single recurring task's detail screen.
 */
@Composable
fun HabitHeatmapCard(
    grid: HabitHeatmap.Grid,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val palette =
        HeatmapPalette(
            future = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
            missed = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
            levels =
                listOf(
                    MaterialTheme.colorScheme.surfaceContainerHighest,
                    primary.copy(alpha = 0.28f),
                    primary.copy(alpha = 0.52f),
                    primary.copy(alpha = 0.76f),
                    primary,
                ),
            todayRing = MaterialTheme.colorScheme.onSurface,
        )
    val locale = LocalLocale.current.platformLocale
    val monthNames = remember(locale) { localizedMonthNames(DateNameStyle.SHORT, locale) }
    val weekdayNames = remember(locale) { localizedDayOfWeekNames(DateNameStyle.NARROW, locale) }
    val formattedRate =
        remember(grid.completionRatePercent, locale) {
            NumberFormat.getPercentInstance(locale).format(grid.completionRatePercent / 100.0)
        }
    val summaryDescription = heatmapContentDescription(grid, formattedRate)

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HeatmapHeader(grid)
            val stats = grid.stats
            if (grid.isPerHabit && stats != null) HabitStatsRow(stats, formattedRate)
            HeatmapGridCanvas(grid, palette, monthNames, weekdayNames, summaryDescription)
            HeatmapLegend(grid, palette)
        }
    }
}

@Composable
private fun heatmapContentDescription(
    grid: HabitHeatmap.Grid,
    formattedRate: String,
): String {
    val weeks = grid.columns.size
    val stats = grid.stats
    return if (grid.isPerHabit && stats != null) {
        stringResource(
            R.string.habit_heatmap_habit_description,
            weeks,
            grid.totalCompletions,
            stats.currentStreak,
            stats.longestStreak,
            formattedRate,
        )
    } else {
        stringResource(
            R.string.habit_heatmap_aggregate_description,
            weeks,
            grid.totalCompletions,
            grid.activeDays,
            grid.bestCurrentStreak,
        )
    }
}

@Composable
private fun HeatmapHeader(grid: HabitHeatmap.Grid) {
    val titleRes = if (grid.isPerHabit) R.string.habit_heatmap_habit_title else R.string.habit_heatmap_title
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (!grid.isPerHabit) {
            val countText =
                pluralStringResource(R.plurals.habit_heatmap_completions, grid.totalCompletions, grid.totalCompletions)
            Text(
                text = countText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HabitStatsRow(
    stats: Habits.Stats,
    formattedRate: String,
) {
    val items =
        listOf(
            stats.currentStreak.toString() to R.string.habit_stat_current_streak,
            stats.longestStreak.toString() to R.string.habit_stat_best_streak,
            formattedRate to R.string.habit_stat_rate_label,
        )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        items.forEach { (value, labelRes) ->
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HeatmapGridCanvas(
    grid: HabitHeatmap.Grid,
    palette: HeatmapPalette,
    monthNames: List<String>,
    weekdayNames: List<String>,
    summaryDescription: String,
) {
    val weekCount = grid.columns.size.coerceAtLeast(1)
    val weekdays = remember(grid.firstDayOfWeek) { HabitHeatmap.weekDayOrder(grid.firstDayOfWeek) }
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val availableForGrid = (maxWidth - WEEKDAY_COL_WIDTH - WEEKDAY_GRID_GAP).coerceAtLeast(1.dp)
        val cellSize =
            ((availableForGrid - CELL_GAP * (weekCount - 1)) / weekCount).coerceIn(MIN_CELL_SIZE, MAX_CELL_SIZE)
        val gridWidth = cellSize * weekCount + CELL_GAP * (weekCount - 1)
        val gridHeight = cellSize * HabitHeatmap.DAYS_PER_WEEK + CELL_GAP * (HabitHeatmap.DAYS_PER_WEEK - 1)
        val step = cellSize + CELL_GAP

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Spacer(Modifier.width(WEEKDAY_COL_WIDTH + WEEKDAY_GRID_GAP))
                Box(modifier = Modifier.width(gridWidth).height(16.dp)) {
                    grid.monthLabels.forEach { label ->
                        Text(
                            text = monthNames[label.month.number - 1],
                            style = labelStyle,
                            color = labelColor,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.offset(x = step * label.columnIndex),
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(WEEKDAY_GRID_GAP),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.width(WEEKDAY_COL_WIDTH).height(gridHeight),
                    verticalArrangement = Arrangement.spacedBy(CELL_GAP),
                ) {
                    weekdays.forEach { day ->
                        Box(
                            modifier = Modifier.height(cellSize).width(WEEKDAY_COL_WIDTH),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (day in LABELLED_WEEKDAYS) {
                                Text(
                                    text = weekdayNames[day.isoDayNumber - 1],
                                    style = labelStyle,
                                    color = labelColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                val canvasModifier =
                    Modifier
                        .width(gridWidth)
                        .height(gridHeight)
                        .semantics { contentDescription = summaryDescription }
                Canvas(modifier = canvasModifier) {
                    val cellPx = cellSize.toPx()
                    val gapPx = CELL_GAP.toPx()
                    val strokePx = TODAY_RING_STROKE.toPx()
                    val corner = CornerRadius(CELL_CORNER_RADIUS.toPx(), CELL_CORNER_RADIUS.toPx())
                    val cellRect = Size(cellPx, cellPx)
                    grid.columns.forEachIndexed { colIdx, week ->
                        val x = colIdx * (cellPx + gapPx)
                        week.forEachIndexed { rowIdx, cell ->
                            val y = rowIdx * (cellPx + gapPx)
                            drawRoundRect(palette.colorFor(cell), Offset(x, y), cellRect, corner)
                            if (cell.isToday) {
                                val inset = strokePx / 2f
                                drawRoundRect(
                                    color = palette.todayRing,
                                    topLeft = Offset(x + inset, y + inset),
                                    size = Size(cellPx - strokePx, cellPx - strokePx),
                                    cornerRadius = corner,
                                    style = Stroke(width = strokePx),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatmapLegend(
    grid: HabitHeatmap.Grid,
    palette: HeatmapPalette,
) {
    val labelStyle = MaterialTheme.typography.labelSmall
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val swatchShape = RoundedCornerShape(2.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (grid.isPerHabit) {
            Box(Modifier.size(LEGEND_SWATCH_SIZE).background(palette.missed, swatchShape))
            Text(stringResource(R.string.habit_heatmap_missed), style = labelStyle, color = labelColor)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(LEGEND_SWATCH_SIZE).background(palette.levelColor(HabitHeatmap.MAX_LEVEL), swatchShape))
            Text(stringResource(R.string.habit_heatmap_done), style = labelStyle, color = labelColor)
        } else {
            Text(stringResource(R.string.habit_heatmap_less), style = labelStyle, color = labelColor)
            for (level in 0..HabitHeatmap.MAX_LEVEL) {
                Box(Modifier.size(LEGEND_SWATCH_SIZE).background(palette.levelColor(level), swatchShape))
            }
            Text(stringResource(R.string.habit_heatmap_more), style = labelStyle, color = labelColor)
        }
    }
}
