package com.vayunmathur.education.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.vayunmathur.education.R
import com.vayunmathur.education.domain.Band
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import java.util.Date

/** A row of up to [max] stars, [stars] of them filled. */
@Composable
fun StarRow(
    stars: Int,
    modifier: Modifier = Modifier,
    max: Int = 3,
) {
    val filled = MaterialTheme.colorScheme.tertiary
    val empty = MaterialTheme.colorScheme.outlineVariant
    val clamped = stars.coerceIn(0, max)
    val description = pluralStringResource(R.plurals.stars_of_max, max, clamped, max)
    Row(
        modifier =
            modifier.clearAndSetSemantics {
                contentDescription = description
            },
    ) {
        repeat(max) { i ->
            IconStar(tint = if (i < clamped) filled else empty)
        }
    }
}

fun bandLabel(band: Band): String =
    when (band) {
        Band.K2 -> "K-2 · Guided Playground"
        Band.ELEMENTARY -> "3-5 · Explorer"
        Band.SCHOLAR -> "6-12 · Scholar"
    }

fun formatEpochDay(
    context: Context,
    day: Long,
): String {
    val millis =
        runCatching {
            LocalDate
                .fromEpochDays(day)
                .atStartOfDayIn(TimeZone.currentSystemDefault())
                .toEpochMilliseconds()
        }.getOrNull() ?: return day.toString()
    return DateFormat.getMediumDateFormat(context).format(Date(millis))
}

/** Integer-average stars (0-3) across a set of skills, unpracticed == 0. */
fun averageStars(
    skillIds: Collection<String>,
    progress: Map<String, com.vayunmathur.education.data.SkillProgress>,
): Int {
    if (skillIds.isEmpty()) return 0
    return skillIds.sumOf { progress[it]?.stars ?: 0 } / skillIds.size
}
