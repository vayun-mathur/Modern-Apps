package com.vayunmathur.rewind.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.rewind.data.RewindRepository
import com.vayunmathur.rewind.data.Segment
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for Rewind's seeded timeline, DayScreen viewer, live reactive ingestion,
 * syncId deduplication/upsert, persistence across relaunch, and clearing back to empty state.
 */
@RunWith(AndroidJUnit4::class)
class JournalTimelineAndViewerE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Before
    fun setUp() {
        RewindTestHarness.resetState(targetContext)
    }

    @After
    fun tearDown() {
        RewindTestHarness.resetState(targetContext)
    }

    @Test
    fun seededTimeline_groupsByDayDescending_andDisplaysSegmentCounts() {
        RewindTestHarness.seedSegments(targetContext, RewindTestHarness.seededMultiDaySegments())
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)

        val newerCard = RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        val olderCard = RewindTestHarness.waitText(device, RewindTestHarness.DATE_OLDER)
        RewindTestHarness.waitText(device, "3 segments")
        RewindTestHarness.waitText(device, "2 segments")

        assertTrue(
            "newer day (${RewindTestHarness.DATE_NEWER}) must render above older day (${RewindTestHarness.DATE_OLDER})",
            newerCard.visibleBounds.top < olderCard.visibleBounds.top,
        )
        assertNull(
            "empty-state title must not render when segments exist",
            device.findObject(By.text(RewindTestHarness.EMPTY_TITLE)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun dayViewer_showsConversationsSpeakersSegmentsInOrder_andBackReturnsToJournal() {
        RewindTestHarness.seedSegments(targetContext, RewindTestHarness.seededMultiDaySegments())
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)

        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.clickText(device, RewindTestHarness.DATE_NEWER)

        // DayScreen header + multi-conversation transcript layout for the newer day.
        val conv1 = RewindTestHarness.waitText(device, "Conversation 1")
        val conv2 = RewindTestHarness.waitText(device, "Conversation 2")
        val seg1 = RewindTestHarness.waitText(device, RewindTestHarness.SEG_NEWER_C1_S1_TEXT)
        val seg2 = RewindTestHarness.waitText(device, RewindTestHarness.SEG_NEWER_C1_S2_TEXT)
        val seg3 = RewindTestHarness.waitText(device, RewindTestHarness.SEG_NEWER_C2_S3_TEXT)
        RewindTestHarness.waitText(device, "Speaker 1")
        RewindTestHarness.waitText(device, "Speaker 2")
        RewindTestHarness.waitText(device, "Speaker 3")

        assertTrue("Conversation 1 must appear above Conversation 2", conv1.visibleBounds.top < conv2.visibleBounds.top)
        assertTrue(
            "earlier utterance must appear above later utterance",
            seg1.visibleBounds.top < seg2.visibleBounds.top,
        )
        assertTrue(
            "Conversation 2 utterance must appear below Conversation 2 header",
            conv2.visibleBounds.top < seg3.visibleBounds.top,
        )
        assertNull(
            "segments from another day must not appear on ${RewindTestHarness.DATE_NEWER}",
            device.findObject(By.text(RewindTestHarness.SEG_OLDER_C1_S1_TEXT)),
        )

        // System back returns to the Journal list.
        device.pressBack()
        RewindTestHarness.waitText(device, RewindTestHarness.WATCH_LOGS_LABEL)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_OLDER)

        // Open the older day and verify isolation.
        RewindTestHarness.clickText(device, RewindTestHarness.DATE_OLDER)
        RewindTestHarness.waitText(device, "Conversation 1")
        RewindTestHarness.waitText(device, RewindTestHarness.SEG_OLDER_C1_S1_TEXT)
        RewindTestHarness.waitText(device, RewindTestHarness.SEG_OLDER_C1_S2_TEXT)
        assertNull(
            "older day only has one conversation",
            device.findObject(By.text("Conversation 2")),
        )
        assertNull(
            "newer day transcript must not leak into older day viewer",
            device.findObject(By.text(RewindTestHarness.SEG_NEWER_C1_S1_TEXT)),
        )

        device.pressBack()
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun liveIngestion_upsertBySyncIdAndClear_updatesTimelineAndPersistsAcrossRelaunch() {
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        RewindTestHarness.waitText(device, RewindTestHarness.EMPTY_TITLE)

        val repo = RewindRepository.get(targetContext.applicationContext)
        val initialText = "Draft partial transcript from watch."
        val finalizedText = "Finalized transcript after utterance completion."

        // Live insert into Room updates the open JournalScreen without relaunching.
        runBlocking {
            repo.add(
                Segment(
                    syncId = "sync-live-upsert",
                    startedAt = RewindTestHarness.DAY_NEWER_BASE_MS + 30_000L,
                    text = initialText,
                    speaker = "Speaker 1",
                    conversationId = "conversation-live-0",
                ),
            )
        }
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, "1 segments")
        assertTrue(
            "empty state did not clear after live segment insert",
            RewindTestHarness.pollUntil(RewindTestHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(RewindTestHarness.EMPTY_TITLE)) == null
            },
        )

        // Upserting the same syncId updates text & speaker in place without creating a duplicate row.
        runBlocking {
            repo.add(
                Segment(
                    syncId = "sync-live-upsert",
                    startedAt = RewindTestHarness.DAY_NEWER_BASE_MS + 30_000L,
                    text = finalizedText,
                    speaker = "Speaker 2",
                    conversationId = "conversation-live-0",
                ),
            )
        }
        RewindTestHarness.waitText(device, "1 segments")

        // Relaunch the activity from scratch and confirm persistence in Room + DayScreen.
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, "1 segments")
        RewindTestHarness.clickText(device, RewindTestHarness.DATE_NEWER)
        RewindTestHarness.waitText(device, finalizedText)
        RewindTestHarness.waitText(device, "Speaker 2")
        assertNull(
            "superseded partial text must not remain after syncId upsert",
            device.findObject(By.text(initialText)),
        )

        // Return to journal and clear storage; UI must reactively return to the empty state.
        device.pressBack()
        RewindTestHarness.waitText(device, RewindTestHarness.DATE_NEWER)
        runBlocking { repo.clear() }
        RewindTestHarness.waitText(device, RewindTestHarness.EMPTY_TITLE)
        RewindTestHarness.waitText(device, RewindTestHarness.EMPTY_HINT)
        assertEquals(packageName, device.currentPackageName)
    }
}
