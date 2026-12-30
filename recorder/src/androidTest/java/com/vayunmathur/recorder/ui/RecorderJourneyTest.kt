package com.vayunmathur.recorder.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Core Recorder journeys: permission granted + empty list state, and real
 * capture -> stop -> rename (Cancel & Confirm) -> delete (Cancel & Confirm)
 * with Room and audio-file side-effect assertions.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class RecorderJourneyTest {
    @Before
    fun setUp() {
        RecorderE2eHarness.clearRecordingsAndFiles()
    }

    @After
    fun tearDown() {
        RecorderE2eHarness.clearRecordingsAndFiles()
    }

    @Test
    fun launch_grantsPermissions_clearsGateAndShowsEmptyList() {
        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.assertMicPermissionGranted()

        RecorderE2eHarness.waitText(device, RecorderE2eHarness.NO_RECORDINGS)
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.NO_RECORDINGS_HINT)
        assertNull(
            "no-matching-recordings message should not appear when search is empty",
            device.findObject(By.text(RecorderE2eHarness.NO_MATCHING_RECORDINGS)),
        )
        assertNotNull(
            "search field never appeared on empty recordings list",
            device.findObject(By.clazz(RecorderE2eHarness.EDIT_TEXT_CLASS)),
        )
        assertEquals(RecorderE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun recordTwoSeconds_stop_rename_delete() {
        val device = RecorderE2eHarness.launchRecorder()
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.NO_RECORDINGS)

        // Start recording: navigates onto dedicated full-screen Route.Recording with centered Stop, live status pill, and waveform.
        val startButton = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.START_RECORDING)
        val startBounds = startButton.visibleBounds
        assertTrue(
            "Start recording button should be horizontally centered: bounds=$startBounds width=${device.displayWidth}",
            abs(startBounds.centerX() - device.displayWidth / 2) <= CENTER_TOLERANCE_PX,
        )
        assertTrue(
            "Start recording button should be circular (square bounds): bounds=$startBounds",
            abs(startBounds.width() - startBounds.height()) <= SHAPE_TOLERANCE_PX,
        )
        startButton.click()
        val stopButton = RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.STOP_RECORDING)
        val stopBounds = stopButton.visibleBounds
        assertTrue(
            "Stop recording button should be horizontally centered: bounds=$stopBounds width=${device.displayWidth}",
            abs(stopBounds.centerX() - device.displayWidth / 2) <= CENTER_TOLERANCE_PX,
        )
        assertTrue(
            "Stop recording button should be circular (square bounds): bounds=$stopBounds",
            abs(stopBounds.width() - stopBounds.height()) <= SHAPE_TOLERANCE_PX,
        )
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.RECORDING_STATUS)
        assertTrue(
            "home list stayed visible after navigating to dedicated recording page",
            RecorderE2eHarness.pollUntil(RecorderE2eHarness.SHORT_TIMEOUT_MS, RecorderE2eHarness.FAST_POLL_MS) {
                device.findObject(By.text(RecorderE2eHarness.NO_RECORDINGS)) == null &&
                    device.findObject(By.clazz(RecorderE2eHarness.EDIT_TEXT_CLASS)) == null
            },
        )
        assertNotNull(
            "live elapsed timer never appeared while recording",
            device.findObject(By.descContains(RecorderE2eHarness.ELAPSED_PREFIX)),
        )

        android.os.SystemClock.sleep(RecorderE2eHarness.RECORD_MS)
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.STOP_RECORDING).click()

        // Effect 1: new recording row with non-zero duration plus a real .m4a file on disk.
        assertTrue(
            "stopping saved no recording with a non-zero duration",
            RecorderE2eHarness.pollUntil {
                device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX)).isNotEmpty() &&
                    RecorderE2eHarness.hasNonZeroDurationRow(device)
            },
        )
        val savedRows = runBlocking { RecorderE2eHarness.repository().getAll() }
        assertEquals("expected exactly one saved recording in Room", 1, savedRows.size)
        val savedRow = savedRows.first()
        assertTrue("recorded file should use .m4a extension: ${savedRow.fileName}", savedRow.fileName.endsWith(".m4a"))
        val recordedFile = requireNotNull(RecorderE2eHarness.repository().fileFor(savedRow))
        RecorderE2eHarness.assertAudioTrackPresent(recordedFile)

        // Effect 2: open detail, test Rename Cancel then Rename Confirm.
        val row = device.findObjects(By.textContains(RecorderE2eHarness.RECORDING_PREFIX)).first()
        row.click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.SHARE_RECORDING)

        RecorderE2eHarness.clickText(device, RecorderE2eHarness.RENAME)
        val cancelField = RecorderE2eHarness.findEditTextInDialog(device, RecorderE2eHarness.RENAME_TITLE)
        cancelField.click()
        cancelField.setText(CANCELLED_TITLE)
        RecorderE2eHarness.clickDialogButton(device, RecorderE2eHarness.RENAME_TITLE, RecorderE2eHarness.CANCEL)
        assertTrue(
            "cancelled rename unexpectedly changed title",
            RecorderE2eHarness.pollUntil(RecorderE2eHarness.SHORT_TIMEOUT_MS, RecorderE2eHarness.FAST_POLL_MS) {
                device.findObject(By.text(savedRow.title)) != null &&
                    device.findObject(By.text(CANCELLED_TITLE)) == null
            },
        )

        RecorderE2eHarness.renameFromDetail(device, RENAMED_TITLE)
        assertTrue(
            "renamed title never appeared on detail",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(RENAMED_TITLE)) != null },
        )
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.BACK_DESC).click()
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.START_RECORDING)
        assertTrue(
            "renamed recording was not listed under its new title",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(RENAMED_TITLE)) != null },
        )

        // Effect 3: Delete Cancel preserves row/file; Delete Confirm removes both and pops detail.
        RecorderE2eHarness.openRecording(device, RENAMED_TITLE)
        RecorderE2eHarness.clickText(device, RecorderE2eHarness.DELETE)
        RecorderE2eHarness.clickDialogButton(device, RecorderE2eHarness.DELETE_TITLE, RecorderE2eHarness.CANCEL)
        RecorderE2eHarness.waitDesc(device, RecorderE2eHarness.SHARE_RECORDING)
        assertTrue("cancelling delete removed audio file", recordedFile.isFile)

        RecorderE2eHarness.deleteRecordingFromDetail(device)
        assertTrue(
            "deleted recording is still listed",
            RecorderE2eHarness.pollUntil { device.findObject(By.text(RENAMED_TITLE)) == null },
        )
        RecorderE2eHarness.waitText(device, RecorderE2eHarness.NO_RECORDINGS)
        assertFalse("audio file remained on disk after delete", recordedFile.exists())
        assertTrue(
            "Room rows remained after delete",
            runBlocking { RecorderE2eHarness.repository().getAll() }.isEmpty(),
        )
        assertEquals(RecorderE2eHarness.packageName, device.currentPackageName)
    }

    private companion object {
        private const val CANCELLED_TITLE = "Journey Cancelled Rename"
        private const val RENAMED_TITLE = "Journey Recording Renamed"
        private const val CENTER_TOLERANCE_PX = 16
        private const val SHAPE_TOLERANCE_PX = 4
    }
}
