package com.vayunmathur.rewind.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.library.wearlink.rewind.WearRewindSegment
import com.vayunmathur.rewind.data.RewindPrefs
import com.vayunmathur.rewind.data.WearRewindStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * E2E journeys for Rewind's Watch logs diagnostics screen (empty, seeded reverse-chronological
 * ordering, corrupt-file recovery, back navigation) and in-process persistence of RewindPrefs
 * and WearRewindStore.
 */
@RunWith(AndroidJUnit4::class)
class WatchLogsAndSettingsE2eTest {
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
    fun watchLogs_emptyState_andBackToJournal() {
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        openWatchLogsFromJournal()

        RewindTestHarness.waitText(device, RewindTestHarness.NO_WATCH_LOGS_TEXT)

        device.pressBack()
        RewindTestHarness.waitText(device, RewindTestHarness.SEARCH_PLACEHOLDER)
        RewindTestHarness.waitText(device, RewindTestHarness.EMPTY_TITLE)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun watchLogs_seededEntries_rendersNewestFirst_andBackToJournal() {
        RewindTestHarness.writeWatchLogs(targetContext, RewindTestHarness.seededWatchLogs())
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        openWatchLogsFromJournal()

        val newestMsg = RewindTestHarness.waitText(device, RewindTestHarness.LOG_MSG_HEARTBEAT)
        val middleMsg = RewindTestHarness.waitText(device, RewindTestHarness.LOG_MSG_SEGMENT)
        val oldestMsg = RewindTestHarness.waitText(device, RewindTestHarness.LOG_MSG_START)
        RewindTestHarness.waitTextContains(device, RewindTestHarness.LOG_TAG_HEARTBEAT)
        RewindTestHarness.waitTextContains(device, RewindTestHarness.LOG_TAG_SEGMENT)
        RewindTestHarness.waitTextContains(device, RewindTestHarness.LOG_TAG_START)

        assertNull(
            "empty watch-logs message must not render when logs exist",
            device.findObject(By.text(RewindTestHarness.NO_WATCH_LOGS_TEXT)),
        )
        assertTrue(
            "newest watch log must render above middle log",
            newestMsg.visibleBounds.top < middleMsg.visibleBounds.top,
        )
        assertTrue(
            "middle watch log must render above oldest log",
            middleMsg.visibleBounds.top < oldestMsg.visibleBounds.top,
        )

        device.pressBack()
        RewindTestHarness.waitText(device, RewindTestHarness.SEARCH_PLACEHOLDER)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun watchLogs_corruptJsonFile_recoversGracefullyToEmptyState() {
        RewindTestHarness.writeRawWatchLogs(targetContext, "{malformed json")
        RewindTestHarness.launchJournal(instrumentation, device, targetContext)
        openWatchLogsFromJournal()

        RewindTestHarness.waitText(device, RewindTestHarness.NO_WATCH_LOGS_TEXT)
        assertEquals(packageName, device.currentPackageName)

        device.pressBack()
        RewindTestHarness.waitText(device, RewindTestHarness.SEARCH_PLACEHOLDER)
    }

    @Test
    fun settingsAndWearStore_persistAndDeduplicateInProcess() =
        runBlocking {
            val prefs = RewindPrefs.get(targetContext)
            assertFalse("captureEnabled must default to false after reset", prefs.captureEnabled.first())
            prefs.setEnabled(true)
            assertTrue("captureEnabled did not persist true", prefs.captureEnabled.first())
            prefs.setEnabled(false)
            assertFalse("captureEnabled did not persist false", prefs.captureEnabled.first())

            val store = WearRewindStore.get(targetContext)
            assertTrue("WearRewindStore must start empty after reset", store.segments.value.isEmpty())
            store.add(
                WearRewindSegment(
                    syncId = "wear-1",
                    startedAt = RewindTestHarness.DAY_NEWER_BASE_MS + 10_000L,
                    text = "Initial wear utterance",
                    speaker = "Speaker 1",
                    conversationId = "conversation-wear-0",
                ),
            )
            store.add(
                WearRewindSegment(
                    syncId = "wear-1",
                    startedAt = RewindTestHarness.DAY_NEWER_BASE_MS + 10_000L,
                    text = "Updated wear utterance",
                    speaker = "Speaker 2",
                    conversationId = "conversation-wear-0",
                ),
            )
            assertEquals(1, store.segments.value.size)
            assertEquals(
                "Updated wear utterance",
                store.segments.value
                    .single()
                    .text,
            )
            assertEquals(
                "Speaker 2",
                store.segments.value
                    .single()
                    .speaker,
            )

            store.clear()
            assertTrue("WearRewindStore must be empty after clear", store.segments.value.isEmpty())
        }

    /**
     * Taps "Watch logs" once Route.Loading has settled on Route.Journal; retries if the first tap
     * landed during the brief Loading -> Journal crossfade where Loading's button callback is a no-op.
     */
    private fun openWatchLogsFromJournal() {
        val navigated =
            RewindTestHarness.pollUntil(RewindTestHarness.CONTENT_TIMEOUT_MS) {
                if (device.findObject(By.text(RewindTestHarness.SEARCH_PLACEHOLDER)) == null) {
                    return@pollUntil true
                }
                val button = device.findObject(By.text(RewindTestHarness.WATCH_LOGS_LABEL))
                if (button != null) {
                    val clickable =
                        device.findObject(
                            By.clickable(true).hasDescendant(By.text(RewindTestHarness.WATCH_LOGS_LABEL)),
                        )
                    if (clickable != null) {
                        clickable.click()
                    } else {
                        val bounds = button.visibleBounds
                        device.click(bounds.centerX(), bounds.centerY())
                    }
                }
                device.findObject(By.text(RewindTestHarness.SEARCH_PLACEHOLDER)) == null
            }
        assertTrue("failed to navigate from Journal to WatchLogsScreen", navigated)
        RewindTestHarness.waitText(device, RewindTestHarness.WATCH_LOGS_LABEL)
    }
}
