package com.vayunmathur.notes.ui

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.notes.Navigation
import com.vayunmathur.notes.Route
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.domain.JOURNAL_PAGE_COUNT
import com.vayunmathur.notes.domain.JOURNAL_TODAY_PAGE
import com.vayunmathur.notes.domain.journalPageForDate
import com.vayunmathur.notes.platform.JournalActions
import com.vayunmathur.notes.platform.JournalUiState
import com.vayunmathur.notes.platform.NoteActions
import com.vayunmathur.notes.platform.NoteUiState
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.seedNotesDb
import com.vayunmathur.notes.ui.components.NoteEditorBody
import com.vayunmathur.notes.ui.dialogs.JournalDatePickerDialog
import com.vayunmathur.notes.ui.dialogs.journalSelectableDates
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class JournalComposeTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val repo get() = seedNotesDb(app)

    private fun vm() = NotesViewModel(app, repo)

    private val fixedToday = LocalDate(2027, 1, 1)
    private val fixedYesterday = LocalDate(2026, 12, 31)

    @BeforeTest fun purge() =
        runBlocking {
            repo.purge()
            repo.deleteAllSnapshots()
        }

    private fun idle() {
        rule.waitForIdle()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun bottomNavSwitchesBetweenNotesAndJournalKeepingEntriesSeparate() {
        runBlocking {
            repo.upsert(Note(title = "Regular Note", content = "regular body", syncId = "reg-1"))
            repo.upsert(
                Note(
                    title = "Secret Diary",
                    content = "journal body",
                    syncId = "jour-1",
                    journalDate = "2026-12-31",
                ),
            )
        }
        val vm = vm()
        rule.setContent { Navigation(vm) }

        rule.waitUntil(timeoutMillis = 8000) {
            runCatching {
                rule.onNodeWithText("Regular Note").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        // Journal entry must NEVER appear in the Notes tab.
        assertEquals(0, rule.onAllNodesWithText("Secret Diary").fetchSemanticsNodes().size)
        rule.onNodeWithText("Notes").assertIsDisplayed()
        rule.onNodeWithText("Journal").assertIsDisplayed()

        // Tap Journal tab: opens directly on today's single Journal day screen.
        rule.onNodeWithText("Journal").performClick()
        rule.waitUntil(timeoutMillis = 8000) {
            runCatching {
                rule.onNodeWithText("Today · ", substring = true).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        // Regular notes are not shown on the Journal tab.
        assertEquals(0, rule.onAllNodesWithText("Regular Note").fetchSemanticsNodes().size)

        // Tap Notes tab: returns to the Notes list.
        rule.onNodeWithText("Notes").performClick()
        rule.waitUntil(timeoutMillis = 8000) {
            runCatching {
                rule.onNodeWithText("Regular Note").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    @Test fun journalPageOpeningEmptyDayCreatesNoPhantomRowAndSavesOnEdit() {
        val stack = NavBackStack<Route>(listOf(Route.Journal))
        val vm = vm()
        var show by mutableStateOf(true)
        rule.setContent {
            val registry = remember { NavResultRegistry() }
            CompositionLocalProvider(LocalNavResultRegistry provides registry) {
                if (show) {
                    JournalPage(stack, vm, today = fixedToday)
                }
            }
        }

        rule.waitUntil(timeoutMillis = 8000) {
            runCatching {
                rule.onNodeWithText("Title").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        rule.onNodeWithText("Today · Jan 1, 2027").assertIsDisplayed()
        // Empty day has disabled Copy/Share/Delete actions and zero DB rows.
        rule.onNodeWithContentDescription("Delete").assertIsNotEnabled()
        assertNull(runBlocking { repo.journalNoteByDateFlow("2027-01-01").first() })

        // Close without typing -> still zero rows in Room (no phantom row).
        rule.runOnUiThread { show = false }
        idle()
        assertTrue(runBlocking { repo.getAllIncludingDeleted() }.isEmpty())

        // Reopen, edit today's journal title, and dispose to trigger immediate flush.
        rule.runOnUiThread { show = true }
        rule.waitUntil(timeoutMillis = 8000) {
            runCatching {
                rule.onNodeWithText("Title").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        rule.onNodeWithText("Title").performTextReplacement("Morning Pages")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Delete").assertIsEnabled()

        rule.runOnUiThread { show = false }
        idle()

        val deadline = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < deadline) {
            if (runBlocking { repo.journalNoteByDateFlow("2027-01-01").first() }?.title == "Morning Pages") break
            Thread.sleep(30)
        }
        val saved = runBlocking { repo.journalNoteByDateFlow("2027-01-01").first() }
        assertNotNull(saved)
        assertEquals("Morning Pages", saved.title)
        assertEquals("2027-01-01", saved.journalDate)
        // Regular notes query remains completely empty.
        assertTrue(runBlocking { repo.getAll() }.isEmpty())
    }

    @Test fun journalPageLoadsSavedEntryAndReCreateAfterDeleteRevivesCleanly() =
        runBlocking {
            val savedId =
                repo.upsert(
                    Note(
                        title = "Initial Entry",
                        content = "Day one",
                        syncId = "jour-revive-1",
                        journalDate = "2027-01-01",
                    ),
                )
            assertTrue(savedId > 0L)
            val loaded = repo.journalNoteByDateFlow("2027-01-01").first()
            assertNotNull(loaded)
            assertEquals("Initial Entry", loaded.title)

            // Delete tombstones the row; querying by date returns null.
            repo.delete(loaded)
            assertNull(repo.journalNoteByDateFlow("2027-01-01").first())

            // Creating a fresh entry on the same date rebinds onto the tombstoned row cleanly.
            val revivedId =
                repo.upsert(
                    Note(
                        title = "Rewritten Entry",
                        content = "Fresh thoughts",
                        syncId = "jour-revive-2",
                        journalDate = "2027-01-01",
                    ),
                )
            assertEquals(savedId, revivedId)
            val revived = repo.journalNoteByDateFlow("2027-01-01").first()
            assertNotNull(revived)
            assertEquals("Rewritten Entry", revived.title)
            assertTrue(repo.getAll().isEmpty())
        }

    @Test fun journalScreenTappingTitleOpensDatePickerAndPastDayShowsTodayButton() {
        var openedPickerFor: LocalDate? = null
        var jumpedToToday = 0
        var selected by mutableStateOf(fixedToday)

        rule.setContent {
            val pagerState =
                rememberPagerState(
                    initialPage = journalPageForDate(selected, fixedToday),
                    pageCount = { JOURNAL_PAGE_COUNT },
                )
            JournalScreen(
                state =
                    JournalUiState(
                        today = fixedToday,
                        selectedDate = selected,
                        currentDayHasContent = true,
                    ),
                actions =
                    object : JournalActions {
                        override fun openDatePicker(date: LocalDate) {
                            openedPickerFor = date
                        }

                        override fun jumpToToday() {
                            jumpedToToday++
                        }
                    },
                pagerState = pagerState,
            ) { _, _ ->
                NoteEditorBody(
                    state =
                        NoteUiState(
                            title = "Entry title",
                            blocks = listOf(NoteBlock.Text("Body text", "b1")),
                        ),
                    actions = NoteActions.Noop,
                )
            }
        }

        rule.onNodeWithText("Today · Jan 1, 2027").assertIsDisplayed()
        rule.onNodeWithText("Today · Jan 1, 2027").performClick()
        assertEquals(fixedToday, openedPickerFor)

        // Switch to a past date -> Today button appears in top bar and jumps back.
        rule.runOnUiThread { selected = fixedYesterday }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Today").assertIsDisplayed()
        rule.onNodeWithContentDescription("Today").performClick()
        assertEquals(1, jumpedToToday)
    }

    @Test fun journalDatePickerDialogShowsEntrySavedAndDispatchesTodayAndPastOnly() {
        var picked: LocalDate? = null
        var dismissed = 0

        rule.setContent {
            JournalDatePickerDialog(
                initialDate = fixedYesterday,
                maxDate = fixedToday,
                entryDates = setOf("2026-12-31"),
                onSelectDate = { picked = it },
                onDismiss = { dismissed++ },
            )
        }

        rule.onNodeWithText("Entry saved").assertIsDisplayed()
        rule.onNode(hasText("Go to date") and hasClickAction()).assertIsEnabled()
        rule.onNode(hasText("Go to date") and hasClickAction()).performClick()
        assertEquals(fixedYesterday, picked)

        // Tapping "Today" jumps straight to maxDate (today).
        picked = null
        rule.onNode(hasText("Today") and hasClickAction()).performClick()
        assertEquals(fixedToday, picked)

        // Cancel dismisses.
        rule.onNode(hasText("Cancel") and hasClickAction()).performClick()
        assertEquals(1, dismissed)
    }

    @Test fun journalPageOpenDatePickerPushesRouteWithIsoDates() {
        val stack = NavBackStack<Route>(listOf(Route.Journal))
        val vm = vm()
        rule.setContent {
            val registry = remember { NavResultRegistry() }
            CompositionLocalProvider(LocalNavResultRegistry provides registry) {
                JournalPage(stack, vm, today = fixedToday)
            }
        }

        rule.waitUntil(timeoutMillis = 8000) {
            runCatching {
                rule.onNodeWithText("Today · Jan 1, 2027").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        rule.onNodeWithText("Today · Jan 1, 2027").performClick()
        rule.waitForIdle()
        assertEquals(
            Route.JournalDatePickerDialog(initialDateIso = "2027-01-01", maxDateIso = "2027-01-01"),
            stack.last(),
        )
    }

    @Test fun journalDatePickerDialogRejectsFutureDates() {
        val midMonthToday = LocalDate(2027, 1, 15)
        val selectable = journalSelectableDates(midMonthToday)
        assertTrue(
            selectable.isSelectableDate(LocalDate(2027, 1, 10).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()),
        )
        assertTrue(selectable.isSelectableDate(midMonthToday.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()))
        assertFalse(
            selectable.isSelectableDate(LocalDate(2027, 1, 16).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()),
        )
        assertFalse(
            selectable.isSelectableDate(LocalDate(2027, 1, 20).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()),
        )
        assertTrue(selectable.isSelectableYear(2027))
        assertTrue(selectable.isSelectableYear(2026))
        assertFalse(selectable.isSelectableYear(2028))

        val picked = mutableListOf<LocalDate>()
        rule.setContent {
            // Even if given a future initialDate, the dialog clamps to maxDate (Jan 15, 2027).
            JournalDatePickerDialog(
                initialDate = LocalDate(2027, 1, 25),
                maxDate = midMonthToday,
                entryDates = emptySet(),
                onSelectDate = { picked += it },
                onDismiss = {},
            )
        }
        rule.onNodeWithText("Jan 15, 2027").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Jan 25, 2027").fetchSemanticsNodes().size)
        rule.onNode(hasText("Go to date") and hasClickAction()).performClick()
        assertEquals(listOf(midMonthToday), picked)
    }

    @Test fun journalScreenPagerAnchoredAtTodayCannotSwipeFuture() {
        var pageCountObserved = 0
        var initialPageObserved = 0
        rule.setContent {
            val pagerState =
                rememberPagerState(
                    initialPage = JOURNAL_TODAY_PAGE,
                    pageCount = { JOURNAL_PAGE_COUNT },
                )
            pageCountObserved = pagerState.pageCount
            initialPageObserved = pagerState.currentPage
            JournalScreen(
                state = JournalUiState(today = fixedToday, selectedDate = fixedToday),
                actions = JournalActions.Noop,
                pagerState = pagerState,
            ) { _, _ ->
                NoteEditorBody(
                    state = NoteUiState(blocks = listOf(NoteBlock.Text("", "t1"))),
                    actions = NoteActions.Noop,
                )
            }
        }
        idle()
        assertEquals(JOURNAL_PAGE_COUNT, pageCountObserved)
        assertEquals(JOURNAL_TODAY_PAGE, initialPageObserved)
        // Today is the very last page, so swiping left past today is impossible.
        assertEquals(pageCountObserved - 1, initialPageObserved)
    }
}
