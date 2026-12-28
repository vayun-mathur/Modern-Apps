package com.vayunmathur.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.calendar.R
import com.vayunmathur.calendar.domain.YearMiniMonthGrid
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlinx.datetime.LocalDate

private val CARD_SHAPE = RoundedCornerShape(14.dp)
private val DAY_BADGE_SIZE = 15.dp
private val EVENT_DOT_SIZE = 3.dp
private val EVENT_DOT_ROW_HEIGHT = 4.dp

/**
 * Compact Material 3 mini-month card for the Year view, showing a localized month header,
 * 1-letter weekday headers, tabular day numerals, Today/selected highlights, and up to
 * three per-calendar colored event dots beneath each busy day.
 */
@Composable
fun YearMiniMonthCard(
    grid: YearMiniMonthGrid,
    monthName: String,
    weekdayLabels: List<String>,
    dayColors: Map<LocalDate, List<Int>>,
    today: LocalDate,
    selectedDate: LocalDate,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCurrentMonth = grid.year == today.year && grid.month == today.month
    val containerColor =
        if (isCurrentMonth) {
            MaterialTheme.colorScheme.surfaceContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        }
    val borderWidth = if (isCurrentMonth) 1.dp else 0.5.dp
    val borderColor =
        if (isCurrentMonth) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        }
    val monthYearDesc = stringResource(R.string.month_year_format, monthName, grid.year)

    Column(
        modifier =
            modifier
                .clip(CARD_SHAPE)
                .background(containerColor)
                .border(borderWidth, borderColor, CARD_SHAPE)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) { contentDescription = monthYearDesc }
                .padding(horizontal = 5.dp, vertical = 6.dp),
    ) {
        Text(
            text = monthName,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp),
            color =
                if (isCurrentMonth) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = if (isCurrentMonth) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            weekdayLabels.forEach { label ->
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    fontSize = 8.5.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
            grid.weeks.forEach { week ->
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    week.forEach { date ->
                        if (date == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            YearMiniDayCell(
                                date = date,
                                colors = dayColors[date].orEmpty(),
                                isToday = date == today,
                                isSelected = date == selectedDate && date != today,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YearMiniDayCell(
    date: LocalDate,
    colors: List<Int>,
    isToday: Boolean,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
) {
    val badgeModifier =
        when {
            isToday ->
                Modifier
                    .size(DAY_BADGE_SIZE)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            isSelected ->
                Modifier
                    .size(DAY_BADGE_SIZE)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))
                    .border(1.dp, MaterialTheme.colorScheme.secondary, CircleShape)
            else -> Modifier.size(DAY_BADGE_SIZE)
        }
    val textColor =
        when {
            isToday -> MaterialTheme.colorScheme.onPrimary
            isSelected -> MaterialTheme.colorScheme.onSecondaryContainer
            colors.isNotEmpty() -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f)
        }
    val fontWeight =
        when {
            isToday -> FontWeight.Bold
            isSelected -> FontWeight.SemiBold
            colors.isNotEmpty() -> FontWeight.Medium
            else -> FontWeight.Normal
        }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(modifier = badgeModifier, contentAlignment = Alignment.Center) {
            Text(
                text = date.day.toString(),
                color = textColor,
                style =
                    TextStyle(
                        fontSize = 9.5.sp,
                        lineHeight = 10.sp,
                        fontWeight = fontWeight,
                        fontFeatureSettings = "tnum",
                        textAlign = TextAlign.Center,
                    ),
                maxLines = 1,
                softWrap = false,
            )
        }
        Row(
            modifier = Modifier.height(EVENT_DOT_ROW_HEIGHT),
            horizontalArrangement = Arrangement.spacedBy(1.5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            colors.forEach { argb ->
                Box(
                    modifier =
                        Modifier
                            .size(EVENT_DOT_SIZE)
                            .clip(CircleShape)
                            .background(Color(argb)),
                )
            }
        }
    }
}
