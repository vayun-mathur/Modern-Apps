package com.vayunmathur.contacts.ui.dialogs

import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.DateNameStyle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Switch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.hasYear
import com.vayunmathur.library.util.LocalNavResultRegistry
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import com.vayunmathur.library.util.localizedMonthNames
import kotlin.math.abs
import kotlin.time.Clock
import java.util.Locale

/** First year on the picker wheel; kept named so the anchor below can be checked against it. */
internal const val PICKER_FIRST_YEAR = 1900

/** Last year on the picker wheel. */
internal const val PICKER_LAST_YEAR = 2100

/**
 * Leap year inside the wheel range used as the starting year for a year-less date.
 *
 * A year-less date arrives on the 1604 sentinel year, which is not on the wheel
 * (1900..2100): the wheel then starts on its first page instead, silently moving
 * the picker's selected year to 1900. 1900 is not a leap year (divisible by 100
 * but not by 400), so the day wheel for February shrank from 29 to 28 days and
 * a 29 February birthday was clamped to 28 February before the user touched
 * anything; confirming with the year switched on saved 1900-02-28. Starting a
 * year-less date on a leap year in range keeps month and day intact whether or
 * not the user switches the year on (and matches the calendar sync anchor).
 */
internal const val NO_YEAR_PICKER_ANCHOR_YEAR = 2000

/**
 * Year the picker wheels start on for [date]: its own year when it has one, or
 * [NO_YEAR_PICKER_ANCHOR_YEAR] for a year-less (1604 sentinel) date.
 */
internal fun pickerInitialYear(date: LocalDate): Int =
    if (date.hasYear) date.year else NO_YEAR_PICKER_ANCHOR_YEAR

@Composable
fun EventDatePickerDialog(id: String, initialDate: LocalDate?, onDismiss: () -> Unit) {
    val registry = LocalNavResultRegistry.current
    val resultScope = rememberCoroutineScope()
    val today = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date }
    val baseDate = initialDate ?: today
    
    val dateKey = initialDate?.toString()
    var includeYear by rememberSaveable(id, dateKey) { mutableStateOf(initialDate?.hasYear ?: true) }

    val years = remember { (PICKER_FIRST_YEAR..PICKER_LAST_YEAR).toList() }
    val months = remember { (1..12).toList() }

    var selectedYear by rememberSaveable(id, dateKey) { mutableIntStateOf(pickerInitialYear(baseDate)) }
    var selectedMonth by rememberSaveable(id, dateKey) { mutableIntStateOf(baseDate.monthNumber) }
    var selectedDay by rememberSaveable(id, dateKey) { mutableIntStateOf(baseDate.day) }

    val effectiveYear = if (includeYear) selectedYear else 1604
    val daysInMonth = remember(selectedMonth, effectiveYear) {
        val nextMonth = if (selectedMonth == 12) 1 else selectedMonth + 1
        val nextYear = if (selectedMonth == 12) effectiveYear + 1 else effectiveYear
        try { LocalDate(nextYear, nextMonth, 1).minus(1, DateTimeUnit.DAY).day } catch (_: Exception) { 31 }
    }
    
    LaunchedEffect(daysInMonth) {
        if (selectedDay > daysInMonth) {
            selectedDay = daysInMonth
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 560.dp),
        confirmButton = {
            TextButton(onClick = {
                val clampedDay = selectedDay.coerceIn(1, daysInMonth)
                val result = LocalDate(effectiveYear, selectedMonth, clampedDay)
                resultScope.launch {
                    registry.dispatchResult(id, result)
                }
                onDismiss()
            }) {
                Text(stringResource(UiR.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(UiR.string.cancel))
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Date Preview — region-aware: ordering, month names and punctuation follow system locale.
                val locale: Locale = LocalLocale.current.platformLocale
                val previewText = try {
                    val date = LocalDate(effectiveYear, selectedMonth, selectedDay.coerceIn(1, daysInMonth))
                    com.vayunmathur.library.ui.DateString.dateWithOptionalYear(date, includeYear, locale)
                } catch (_: Exception) { "" }

                Text(
                    text = previewText,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(bottom = 24.dp)
                )

                // Spinners — wheel order follows the system date field order (MDY / DMY / YMD).
                val fieldOrder = remember(locale) { com.vayunmathur.library.ui.DateString.dateFieldOrder(locale) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (field in fieldOrder) {
                        when (field) {
                            com.vayunmathur.library.ui.DateString.DateField.MONTH -> WheelPicker(
                                items = months.map { localizedMonthNames(DateNameStyle.SHORT, locale)[it - 1] },
                                initialIndex = selectedMonth - 1,
                                onIndexSelected = { selectedMonth = it + 1 },
                                modifier = Modifier.weight(1f)
                            )
                            com.vayunmathur.library.ui.DateString.DateField.DAY -> WheelPicker(
                                items = (1..daysInMonth).map { it.toString() },
                                initialIndex = (selectedDay - 1).coerceIn(0, daysInMonth - 1),
                                onIndexSelected = { selectedDay = it + 1 },
                                modifier = Modifier.weight(1f)
                            )
                            com.vayunmathur.library.ui.DateString.DateField.YEAR -> WheelPicker(
                                items = years.map { it.toString() },
                                initialIndex = years.indexOf(selectedYear).coerceAtLeast(0),
                                onIndexSelected = { selectedYear = years[it] },
                                modifier = Modifier.weight(1f),
                                enabled = includeYear
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Include Year Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = includeYear,
                            role = Role.Switch,
                            onValueChange = { includeYear = it },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.include_year),
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = includeYear,
                        onCheckedChange = null,
                    )
                }
            }
        },
        shape = RoundedCornerShape(28.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WheelPicker(
    modifier: Modifier = Modifier,
    items: List<String>,
    initialIndex: Int,
    onIndexSelected: (Int) -> Unit,
    enabled: Boolean = true
) {
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(0, items.size - 1)) { items.size }
    
    LaunchedEffect(pagerState.currentPage) {
        onIndexSelected(pagerState.currentPage)
    }
    
    // Support dynamic items count (e.g. days in month changing)
    LaunchedEffect(items.size) {
        if (pagerState.currentPage >= items.size) {
            pagerState.scrollToPage(items.size - 1)
        }
    }

    Box(modifier = modifier.alpha(if (enabled) 1f else 0.3f)) {
        // Selection Highlighters
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .align(Alignment.Center)
                .background(Color.Transparent)
        ) {
            HorizontalDivider(modifier = Modifier.align(Alignment.TopCenter), color = MaterialTheme.colorScheme.outlineVariant)
            HorizontalDivider(modifier = Modifier.align(Alignment.BottomCenter), color = MaterialTheme.colorScheme.outlineVariant)
        }

        VerticalPager(
            state = pagerState,
            modifier = Modifier.height(160.dp),
            contentPadding = PaddingValues(vertical = 60.dp),
            userScrollEnabled = enabled
        ) { page ->
            // currentPageOffsetFraction changes every frame while scrolling: read it in the
            // graphicsLayer block (draw phase) and, for the composition-phase bold flag, behind
            // derivedStateOf so recomposition only happens when the flag actually flips.
            val isFocused by remember(pagerState, page) {
                derivedStateOf {
                    abs((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction) < 0.5f
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val absOffset =
                            abs((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                        val scale = 1f - (absOffset * 0.2f).coerceIn(0f, 0.4f)
                        scaleX = scale
                        scaleY = scale
                        alpha = 1f - (absOffset * 0.5f).coerceIn(0f, 0.7f)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = items.getOrNull(page) ?: "",
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontWeight = if (isFocused) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 18.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
