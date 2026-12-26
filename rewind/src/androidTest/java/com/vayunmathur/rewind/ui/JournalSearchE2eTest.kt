package com.vayunmathur.rewind.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for Rewind's scaffold-hosted search bar: case-insensitive transcript filtering,
 * speaker filtering, no-match empty state, clear-button reset, and query retention across
 * DayScreen navigation round-trips.
 */
@RunWith(AndroidJUnit4::class)
class JournalSearchE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Before
    fun setUp() {
        RewindTestHarness.resetState(targetContext)
        RewindTestHarness.seedSegments(targetContext, RewindTestHarness.seededMultiDaySegments())
    }

    @After
    fun tearDown() {
        RewindTestHarness.resetState(targetContext)
    }

    @Test
    fun search_filtersByTranscriptText_caseInsensitive_andClearRestoresAllDays() {
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_OLDER)

        // Uppercase query must match lowercase "roadmap" in the newer day only.
        RewindTestHarness.setSearchQuery(device, "ROADMAP")

        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, "1 segments")
        assertTrue(
            "non-matching older day stayed visible after text search",
            RewindTestHarness.pollUntil(RewindTestHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(RewindTestHarness.DATE_OLDER)) == null
            },
        )

        // Clearing via the search bar's trailing Close icon restores both days and full counts.
        RewindTestHarness.clearSearchQuery(device)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, "3 segments")
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_OLDER)
        RewindTestHarness.waitText(device, "2 segments")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun search_filtersBySpeakerName() {
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_OLDER)

        // Only the newer day has Speaker 3.
        RewindTestHarness.setSearchQuery(device, "speaker 3")

        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, "1 segments")
        assertTrue(
            "day without Speaker 3 stayed visible during speaker search",
            RewindTestHarness.pollUntil(RewindTestHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(RewindTestHarness.DATE_OLDER)) == null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun search_noMatch_showsNoMatchingState_andClearRestoresTimeline() {
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)

        RewindTestHarness.setSearchQuery(device, "zzzz-no-such-transcript")

        RewindTestHarness.waitText(device, RewindTestHarness.NO_MATCHING_TITLE)
        assertNull(
            "generic empty title must not show during a non-blank search",
            device.findObject(By.text(RewindTestHarness.EMPTY_TITLE)),
        )
        assertNull(
            "watch hint must not show during a non-blank search",
            device.findObject(By.text(RewindTestHarness.EMPTY_HINT)),
        )
        assertTrue(
            "day cards must hide when search has zero matches",
            RewindTestHarness.pollUntil(RewindTestHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(RewindTestHarness.DATE_NEWER)) == null &&
                    device.findObject(By.text(RewindTestHarness.DATE_OLDER)) == null
            },
        )

        RewindTestHarness.clearSearchQuery(device)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_OLDER)
        assertTrue(
            "no-matching state stayed visible after clearing search",
            RewindTestHarness.pollUntil(RewindTestHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(RewindTestHarness.NO_MATCHING_TITLE)) == null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun search_openFilteredDay_showsFullDayContext_andBackPreservesQuery() {
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)

        RewindTestHarness.setSearchQuery(device, "espresso")
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, "1 segments")
        assertTrue(
            "older day must be filtered out before opening matched day",
            RewindTestHarness.pollUntil(RewindTestHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(RewindTestHarness.DATE_OLDER)) == null
            },
        )

        // Opening the matched day shows full context (all conversations on that day).
        RewindTestHarness.clickText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, RewindTestHarness.SEG_NEWER_C1_S1_TEXT)
        RewindTestHarness.waitText(device, RewindTestHarness.SEG_NEWER_C1_S2_TEXT)
        RewindTestHarness.waitText(device, RewindTestHarness.SEG_NEWER_C2_S3_TEXT)

        // Navigating back retains the active search filter in RewindViewModel.
        device.pressBack()
        RewindTestHarness.waitText(device, RewindTestHarness.WATCH_LOGS_LABEL)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, "1 segments")
        assertNull(
            "older day reappeared prematurely; active search query was not preserved",
            device.findObject(By.text(RewindTestHarness.DATE_OLDER)),
        )
        assertEquals(packageName, device.currentPackageName)
    }
}
