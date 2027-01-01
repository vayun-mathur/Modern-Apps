package com.vayunmathur.notes.domain

import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.data.body
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** Number of days the journal pager spans up to and including today (~27 years of history). */
const val JOURNAL_PAGE_COUNT = 10_000

/** Page index of today in the journal pager (the rightmost, maximum page). */
const val JOURNAL_TODAY_PAGE = JOURNAL_PAGE_COUNT - 1

/** Maps a journal pager [pageIndex] to its [LocalDate], anchored so [JOURNAL_TODAY_PAGE] == [today]. */
fun journalDateForPage(
    pageIndex: Int,
    today: LocalDate,
): LocalDate {
    val clamped = pageIndex.coerceIn(0, JOURNAL_TODAY_PAGE)
    val daysBack = JOURNAL_TODAY_PAGE - clamped
    return today.minus(daysBack, DateTimeUnit.DAY)
}

/**
 * Maps [date] to its pager index anchored at [today].
 * Future dates clamp to [JOURNAL_TODAY_PAGE] (today) and dates earlier than the pager window
 * clamp to 0.
 */
fun journalPageForDate(
    date: LocalDate,
    today: LocalDate,
): Int {
    val daysBack = (today.toEpochDays() - date.toEpochDays()).toInt()
    return (JOURNAL_TODAY_PAGE - daysBack).coerceIn(0, JOURNAL_TODAY_PAGE)
}

/** Earliest selectable date in the journal pager anchored at [today]. */
fun journalMinDate(today: LocalDate): LocalDate = today.minus(JOURNAL_TODAY_PAGE, DateTimeUnit.DAY)

/** True when [date] is selectable in the journal (today or in the past, within the pager window). */
fun isSelectableJournalDate(
    date: LocalDate,
    today: LocalDate,
): Boolean = date <= today && date >= journalMinDate(today)

/** Clamps [date] so future dates never pass [today] and dates stay within the journal window. */
fun clampJournalDate(
    date: LocalDate,
    today: LocalDate,
): LocalDate =
    when {
        date > today -> today
        date < journalMinDate(today) -> journalMinDate(today)
        else -> date
    }

/** Formats [date] as canonical ISO-8601 `YYYY-MM-DD` for [Note.journalDate]. */
fun formatJournalIso(date: LocalDate): String = date.toString()

/** Parses a canonical ISO-8601 `YYYY-MM-DD` string, returning null on blank or malformed input. */
fun parseJournalIsoOrNull(raw: String?): LocalDate? {
    val trimmed = raw?.trim()?.takeIf { it.length == 10 } ?: return null
    return try {
        LocalDate.parse(trimmed)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/**
 * True when a journal entry carries any user-authored content worth persisting:
 * non-blank title, tags, any non-blank text block, or any image or ink block.
 */
fun hasJournalContent(
    title: String,
    tags: List<String>,
    blocks: List<NoteBlock>,
): Boolean =
    title.isNotBlank() ||
        tags.isNotEmpty() ||
        blocks.any { block ->
            when (block) {
                is NoteBlock.Text -> block.markdown.isNotBlank()
                is NoteBlock.Image -> true
                is NoteBlock.Ink -> block.strokes.isNotEmpty()
            }
        }

/** Convenience overload checking whether [this] note carries journal content worth persisting. */
fun Note.hasJournalContent(): Boolean = hasJournalContent(title, tags, body().blocks)
