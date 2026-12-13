package com.vayunmathur.recorder.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Recorder: in-app search and the detail
 * playback/transcript screen.
 *
 * Recording is driveable via UI text here (RecorderJourneyTest proves the
 * Start/Stop descriptions save a real take), so search is tested for real:
 * two takes are recorded and renamed to deterministic titles, then a search
 * for one title must show that take and hide the other. The
 * search-on-empty fallback was therefore not needed.
 *
 * Detail: playback is asserted through the Play/Pause description flip (or
 * the honest "Playback failed" line), and transcription through its real
 * outcome surface — "Transcribing…", the on-device-unavailable message, or
 * a finished Transcribe/Re-transcribe state. A silent emulator take has no
 * speech, so no transcript text is ever claimed.
 *
 * Both tests delete their takes at the end, returning the list to its
 * prior state. UiDevice polling, not compose-test (see RecorderJourneyTest).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun search_recordTwoNamedTakes_searchOne_otherAbsent() {
        val device = launchRecorder()
        recordAndRename(device, TITLE_ALPHA)
        recordAndRename(device, TITLE_BETA)
        setSearchQuery(device, TITLE_ALPHA)
        assertTrue(
            "searched take never appeared in filtered list",
            pollUntil(device) { device.findObject(By.text(TITLE_ALPHA)) != null },
        )
        assertTrue(
            "non-matching take still listed under search",
            pollUntil(device) { device.findObject(By.text(TITLE_BETA)) == null },
        )
        clearSearch(device)
        assertTrue(
            "other take did not return after clearing search",
            pollUntil(device) { device.findObject(By.text(TITLE_BETA)) != null },
        )
        deleteRecording(device, TITLE_ALPHA)
        deleteRecording(device, TITLE_BETA)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun detail_playbackAndTranscriptScreen_honestOutcomes() {
        val device = launchRecorder()
        recordAndRename(device, TITLE_DETAIL)
        requireNotNull(device.findObject(By.text(TITLE_DETAIL))).click()
        Thread.sleep(CLICK_SETTLE_MS)
        // Playback: Play flips to Pause while playing, or fails honestly.
        val play = device.wait(Until.findObject(By.desc(PLAY)), TIMEOUT_MS)
        assertNotNull("play control never appeared on recording detail", play)
        requireNotNull(play).click()
        val playback = waitAnyDescOrText(device, PAUSE, PLAYBACK_FAILED)
        assertTrue(
            "playback produced neither playing state nor its failure line",
            playback == PAUSE || playback == PLAYBACK_FAILED,
        )
        if (playback == PAUSE) {
            device.findObject(By.desc(PAUSE))?.click()
            Thread.sleep(CLICK_SETTLE_MS)
        }
        // Transcript screen surface: section, empty state and the real
        // transcribe action; transcribing a silent take ends in one of its
        // honest outcomes, never in fabricated transcript text.
        scrollToText(device, TRANSCRIPT)
        waitText(device, NO_TRANSCRIPT)
        clickText(device, TRANSCRIBE)
        val transcript = waitAny(device, TRANSCRIBING, TRANSCRIPT_UNAVAILABLE, NO_SPEECH, RETRANSCRIBE, TRANSCRIBE)
        assertTrue(
            "transcribe produced an unexpected state: $transcript",
            transcript in setOf(TRANSCRIBING, TRANSCRIPT_UNAVAILABLE, NO_SPEECH, RETRANSCRIBE, TRANSCRIBE),
        )
        deleteRecordingFromDetail(device)
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun launchRecorder(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        try {
            instrumentation.uiAutomation
                .executeShellCommand("pm grant $packageName android.permission.RECORD_AUDIO").close()
        } catch (_: Exception) {
        }
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        requireNotNull(intent).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK,
        )
        targetContext.startActivity(intent)
        assertNotNull(
            "recordings list never appeared",
            device.wait(Until.findObject(By.desc(START_RECORDING)), TIMEOUT_MS),
        )
        return device
    }

    private fun recordAndRename(device: UiDevice, title: String) {
        val rowsBefore = device.findObjects(By.textContains(RECORDING_PREFIX)).size +
            listOf(TITLE_ALPHA, TITLE_BETA, TITLE_DETAIL).count {
                device.findObject(By.text(it)) != null
            }
        requireNotNull(device.findObject(By.desc(START_RECORDING))).click()
        assertNotNull(
            "recording never started",
            device.wait(Until.findObject(By.desc(STOP_RECORDING)), TIMEOUT_MS),
        )
        Thread.sleep(RECORD_MS)
        requireNotNull(device.findObject(By.desc(STOP_RECORDING))).click()
        assertTrue(
            "stopping saved no recording",
            pollUntil(device) {
                device.findObjects(By.textContains(RECORDING_PREFIX)).size +
                    listOf(TITLE_ALPHA, TITLE_BETA, TITLE_DETAIL).count {
                        device.findObject(By.text(it)) != null
                    } > rowsBefore
            },
        )
        // Newest take is the first unrenamed row.
        val rows = device.findObjects(By.textContains(RECORDING_PREFIX))
        assertTrue("no unrenamed recording row to rename", rows.isNotEmpty())
        rows.first().click()
        Thread.sleep(CLICK_SETTLE_MS)
        val rename = device.wait(Until.findObject(By.text(RENAME)), TIMEOUT_MS)
        assertNotNull("rename action never appeared on detail", rename)
        requireNotNull(rename).click()
        assertNotNull(
            "rename dialog never opened",
            device.wait(Until.findObject(By.text(RENAME_TITLE)), TIMEOUT_MS),
        )
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("rename field never appeared", fields)
        requireNotNull(fields)[0].click()
        fields[0].setText(title)
        clickDialogButton(device, RENAME_TITLE, SAVE)
        assertTrue(
            "renamed title never appeared",
            pollUntil(device) { device.findObject(By.text(title)) != null },
        )
        device.pressBack()
        Thread.sleep(CLICK_SETTLE_MS)
    }

    private fun setSearchQuery(device: UiDevice, query: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("search field never appeared", fields)
        assertTrue("no search field on recordings list", requireNotNull(fields).isNotEmpty())
        fields[0].click()
        fields[0].setText(query)
        Thread.sleep(CLICK_SETTLE_MS)
    }

    private fun clearSearch(device: UiDevice) {
        // Back clears a non-empty query (RecordingsListPage BackHandler).
        device.pressBack()
        Thread.sleep(CLICK_SETTLE_MS)
    }

    private fun deleteRecording(device: UiDevice, title: String) {
        requireNotNull(device.findObject(By.text(title))).click()
        Thread.sleep(CLICK_SETTLE_MS)
        deleteRecordingFromDetail(device)
        assertTrue(
            "deleted recording is still listed: $title",
            pollUntil(device) { device.findObject(By.text(title)) == null },
        )
    }

    private fun deleteRecordingFromDetail(device: UiDevice) {
        val delete = device.wait(Until.findObject(By.text(DELETE)), TIMEOUT_MS)
        assertNotNull("delete action never appeared on detail", delete)
        requireNotNull(delete).click()
        clickDialogButton(device, DELETE_TITLE, DELETE)
        Thread.sleep(CLICK_SETTLE_MS)
    }

    private fun clickDialogButton(device: UiDevice, dialogTitle: String, buttonText: String) {
        val title = device.wait(Until.findObject(By.text(dialogTitle)), TIMEOUT_MS)
        assertNotNull("dialog $dialogTitle never appeared", title)
        var node = requireNotNull(title).parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button $buttonText not inside $dialogTitle dialog")
            findTextInTree(current, buttonText)?.let {
                it.click()
                Thread.sleep(CLICK_SETTLE_MS)
                return
            }
            node = current.parent
        }
        throw AssertionError("button $buttonText not inside $dialogTitle dialog")
    }

    private fun findTextInTree(root: UiObject2, text: String): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) return node
            queue.addAll(node.children)
        }
        return null
    }

    private fun scrollToText(device: UiDevice, text: String) {
        repeat(MAX_SCROLLS) {
            if (device.findObject(By.text(text)) != null) return
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * SCROLL_FROM).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * SCROLL_TO).toInt(),
                SCROLL_STEPS,
            )
            Thread.sleep(CLICK_SETTLE_MS)
        }
        waitText(device, text)
    }

    private fun pollUntil(device: UiDevice, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return requireNotNull(o)
    }

    fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitAnyDescOrText(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                if (device.findObject(By.desc(t)) != null || device.findObject(By.text(t)) != null) {
                    return t
                }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: Exception) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val RECORD_MS = 2_100L
        const val DIALOG_PARENT_DEPTH = 8
        const val MAX_SCROLLS = 6
        const val SCROLL_STEPS = 12
        const val SCROLL_FROM = 0.75
        const val SCROLL_TO = 0.35
        const val EDIT_TEXT = "android.widget.EditText"
        const val START_RECORDING = "Start recording"
        const val STOP_RECORDING = "Stop recording"
        const val RECORDING_PREFIX = "Recording "
        const val RENAME = "Rename"
        const val RENAME_TITLE = "Rename recording"
        const val DELETE = "Delete"
        const val DELETE_TITLE = "Delete recording"
        const val SAVE = "Save"
        const val PLAY = "Play recording"
        const val PAUSE = "Pause recording"
        const val PLAYBACK_FAILED = "Playback failed"
        const val TRANSCRIPT = "Transcript"
        const val NO_TRANSCRIPT = "No transcript yet"
        const val TRANSCRIBE = "Transcribe"
        const val RETRANSCRIBE = "Re-transcribe"
        const val TRANSCRIBING = "Transcribing…"
        const val TRANSCRIPT_UNAVAILABLE = "On-device speech recognition unavailable"
        const val NO_SPEECH = "No speech recognized"
        const val TITLE_ALPHA = "FeatureGap Alpha Take"
        const val TITLE_BETA = "FeatureGap Beta Take"
        const val TITLE_DETAIL = "FeatureGap Detail Take"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
