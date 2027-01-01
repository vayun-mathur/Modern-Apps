package com.vayunmathur.notes.domain

import com.vayunmathur.library.ink.SerializedPoint
import com.vayunmathur.library.ink.SerializedStroke
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.data.NoteBody
import com.vayunmathur.notes.data.withBody
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JournalDateTest {
    private val today = LocalDate(2027, 1, 1)

    @Test fun todayIsMaxPageAndPastDaysStepBackward() {
        assertEquals(JOURNAL_TODAY_PAGE, journalPageForDate(today, today))
        assertEquals(today, journalDateForPage(JOURNAL_TODAY_PAGE, today))

        val yesterday = LocalDate(2026, 12, 31)
        assertEquals(JOURNAL_TODAY_PAGE - 1, journalPageForDate(yesterday, today))
        assertEquals(yesterday, journalDateForPage(JOURNAL_TODAY_PAGE - 1, today))

        val pastDate = LocalDate(2024, 2, 29) // leap day
        val pastPage = journalPageForDate(pastDate, today)
        assertTrue(pastPage in 0 until JOURNAL_TODAY_PAGE)
        assertEquals(pastDate, journalDateForPage(pastPage, today))
    }

    @Test fun futureDatesAreRejectedAndClampedToToday() {
        val tomorrow = LocalDate(2027, 1, 2)
        val nextYear = LocalDate(2028, 6, 15)

        assertFalse(isSelectableJournalDate(tomorrow, today))
        assertFalse(isSelectableJournalDate(nextYear, today))
        assertTrue(isSelectableJournalDate(today, today))
        assertTrue(isSelectableJournalDate(LocalDate(2026, 12, 31), today))

        assertEquals(today, clampJournalDate(tomorrow, today))
        assertEquals(today, clampJournalDate(nextYear, today))
        assertEquals(JOURNAL_TODAY_PAGE, journalPageForDate(tomorrow, today))
        assertEquals(JOURNAL_TODAY_PAGE, journalPageForDate(nextYear, today))
        assertEquals(today, journalDateForPage(JOURNAL_TODAY_PAGE + 50, today))
    }

    @Test fun datesBeforeWindowClampToMinPage() {
        val min = journalMinDate(today)
        assertTrue(isSelectableJournalDate(min, today))
        assertEquals(0, journalPageForDate(min, today))
        assertEquals(min, journalDateForPage(0, today))

        val tooOld = LocalDate(1950, 1, 1)
        assertFalse(isSelectableJournalDate(tooOld, today))
        assertEquals(min, clampJournalDate(tooOld, today))
        assertEquals(0, journalPageForDate(tooOld, today))
        assertEquals(min, journalDateForPage(-5, today))
    }

    @Test fun isoFormatAndParseRoundTripAndRejectMalformed() {
        assertEquals("2027-01-01", formatJournalIso(today))
        assertEquals(today, parseJournalIsoOrNull("2027-01-01"))
        assertEquals(LocalDate(2026, 12, 31), parseJournalIsoOrNull(" 2026-12-31 "))
        assertNull(parseJournalIsoOrNull(null))
        assertNull(parseJournalIsoOrNull(""))
        assertNull(parseJournalIsoOrNull("not-a-date"))
        assertNull(parseJournalIsoOrNull("2027-02-30"))
        assertNull(parseJournalIsoOrNull("2027-1-1"))
    }

    @Test fun hasJournalContentDetectsMeaningfulEditsOnly() {
        val blank = Note(title = "", content = "", journalDate = "2027-01-01")
        assertFalse(blank.hasJournalContent())

        val whitespaceOnly = blank.copy(title = "   ", content = "\n  \t")
        assertFalse(whitespaceOnly.hasJournalContent())

        val emptyBlocks =
            blank.withBody(
                NoteBody(listOf(NoteBlock.Text("   ", "t1"), NoteBlock.Ink(emptyList(), id = "k1"))),
            )
        assertFalse(emptyBlocks.hasJournalContent())

        assertTrue(blank.copy(title = "Morning").hasJournalContent())
        assertTrue(blank.copy(tags = listOf("daily")).hasJournalContent())
        assertTrue(
            blank.withBody(NoteBody(listOf(NoteBlock.Text("Hello", "t1")))).hasJournalContent(),
        )
        assertTrue(
            blank.withBody(NoteBody(listOf(NoteBlock.Image("abc.jpg", id = "img1")))).hasJournalContent(),
        )
        val stroke = SerializedStroke("pen", 4f, 0xFF112233.toInt(), 0.1f, listOf(SerializedPoint(1f, 2f, 0)))
        assertTrue(
            blank.withBody(NoteBody(listOf(NoteBlock.Ink(listOf(stroke), id = "k2")))).hasJournalContent(),
        )
    }
}
