package com.vayunmathur.education.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.education.R
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.AssistChipDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn

/**
 * A parent-set deadline surfaced as a gentle, non-punitive chip. Overdue is
 * shown in the error color but phrased softly by callers.
 */
@Composable
fun DeadlineChip(
    dueEpochDay: Long,
    modifier: Modifier = Modifier,
    todayEpochDay: Long? = null,
) {
    // kotlinx-datetime's LocalDate has no now()/toEpochDay() — today comes from the clock,
    // and the epoch-day accessor is toEpochDays() (Long).
    val today = todayEpochDay ?: Clock.System.todayIn(TimeZone.currentSystemDefault()).toEpochDays()
    val diff = dueEpochDay - today
    val (label, color) = when {
        diff < 0 -> stringResource(R.string.past_due) to MaterialTheme.colorScheme.error
        diff == 0L -> stringResource(R.string.due_today) to MaterialTheme.colorScheme.tertiary
        diff == 1L -> stringResource(R.string.due_tomorrow) to MaterialTheme.colorScheme.primary
        else -> {
            val days = diff.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            pluralStringResource(R.plurals.due_in_days, days, days) to MaterialTheme.colorScheme.primary
        }
    }
    AssistChip(
        onClick = {},
        enabled = false,
        modifier = modifier,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = AssistChipDefaults.assistChipColors(disabledLabelColor = color),
    )
}
