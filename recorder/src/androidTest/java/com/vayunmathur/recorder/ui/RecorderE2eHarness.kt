package com.vayunmathur.recorder.ui

import android.Manifest
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.recorder.data.RecorderRepository
import com.vayunmathur.recorder.data.Recording
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * Shared deterministic UiAutomator harness for `:recorder` E2E tests.
 *
 * Uses [SystemClock.uptimeMillis] exclusively for wait deadlines (never wall-clock time)
 * and fixed timestamps / deterministic PCM audio bytes for seeded fixtures so every test
 * runs reliably offline on headless `Medium_Phone`.
 */
internal object RecorderE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val HOME_KEY_TIMEOUT_MS = 2_000L
    const val BACK_SETTLE_MS = 1_500L
    const val POLL_MS = 200L
    const val FAST_POLL_MS = 100L
    const val CLICK_SETTLE_MS = 400L
    const val RECORD_MS = 2_200L
    const val DIALOG_PARENT_DEPTH = 10
    const val MAX_SCROLLS = 6
    const val MAX_BACK_CLEAR_ATTEMPTS = 4
    const val SCROLL_STEPS = 12
    const val SCROLL_DOWN_FROM = 0.75
    const val SCROLL_DOWN_TO = 0.30
    const val SCROLL_UP_FROM = 0.30
    const val SCROLL_UP_TO = 0.75

    // Deterministic fixture timestamps (fixed epoch millis, never clock-derived).
    const val FIXED_TIME_OLDER = 1_760_000_000_000L
    const val FIXED_TIME_MID = 1_760_086_400_000L
    const val FIXED_TIME_NEWER = 1_760_172_800_000L

    // UI strings and content descriptions matching recorder/src/main/res/values/strings.xml.
    const val APP_NAME = "Recorder"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val NO_RECORDINGS = "No recordings yet"
    const val NO_RECORDINGS_HINT = "Tap record to start"
    const val NO_MATCHING_RECORDINGS = "No matching recordings"
    const val RECORDING_NOT_FOUND = "Recording not found"
    const val RECORDING_STATUS = "Recording\u2026"
    const val START_RECORDING = "Start recording"
    const val STOP_RECORDING = "Stop recording"
    const val RECORDING_SAVED = "Recording saved"
    const val RECORDING_PREFIX = "Recording "
    const val DURATION_SEPARATOR = "\u00B7"
    const val SEARCH_PLACEHOLDER = "Search"
    const val CLOSE_DESC = "Close"
    const val BACK_DESC = "Back"
    const val SHARE_RECORDING = "Share recording"
    const val SHARE_FAILED = "Unable to share recording"
    const val PLAY_RECORDING = "Play recording"
    const val PAUSE_PLAYBACK = "Pause playback"
    const val PLAYBACK_POSITION = "Playback position"
    const val PLAYBACK_FAILED = "Playback failed"
    const val ELAPSED_PREFIX = "Elapsed "
    const val ELAPSED_ZERO = "Elapsed 0:00"
    const val TOTAL_DURATION_PREFIX = "Total duration "
    const val RENAME = "Rename"
    const val RENAME_TITLE = "Rename recording"
    const val DELETE = "Delete"
    const val DELETE_TITLE = "Delete recording"
    const val SAVE = "Save"
    const val CANCEL = "Cancel"
    const val TRANSCRIPT = "Transcript"
    const val NO_TRANSCRIPT = "No transcript yet"
    const val TRANSCRIBE = "Transcribe"
    const val RETRANSCRIBE = "Re-transcribe"
    const val TRANSCRIBING = "Transcribing\u2026"
    const val TRANSCRIPT_PLAYBACK_HINT = "Transcribing on device\u2026"
    const val TRANSCRIPT_UNAVAILABLE = "On-device speech recognition unavailable"
    const val TRANSCRIPT_SAVED = "Transcript saved"
    const val NO_SPEECH = "No speech recognized"
    const val SPEECH_RECOGNITION_ERROR = "Speech recognition failed"
    const val RECOGNIZER_BUSY = "Speech recognizer busy"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    val NON_ZERO_DURATION = Regex("(?:[1-9]\\d*:\\d{2}|0:[1-9]\\d|0:0[1-9])")

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private const val WAV_SAMPLE_RATE = 16_000
    private const val WAV_CHANNELS = 1
    private const val WAV_BITS_PER_SAMPLE = 16
    private const val WAV_HEADER_SIZE = 44
    private const val TONE_FREQUENCY_HZ = 440.0
    private const val TONE_AMPLITUDE = 2_000.0

    val targetContext: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    val packageName: String
        get() = targetContext.packageName

    fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    fun repository(): RecorderRepository = RecorderRepository.get(targetContext)

    fun grantAllRequestedPermissions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val uiAutomation: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val pkg = packageName
        val info =
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        try {
            uiAutomation.executeShellCommand("pm grant $pkg ${Manifest.permission.RECORD_AUDIO}").close()
        } catch (_: SecurityException) {
        } catch (_: IOException) {
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    fun assertMicPermissionGranted() {
        assertEquals(
            "RECORD_AUDIO permission was not granted",
            PackageManager.PERMISSION_GRANTED,
            ContextCompat.checkSelfPermission(targetContext, Manifest.permission.RECORD_AUDIO),
        )
    }

    fun clearRecordingsAndFiles() {
        val repo = repository()
        runBlocking {
            for (existing in repo.getAll()) {
                repo.delete(existing.id)
            }
        }
        repo.recordingsDir(create = false).listFiles()?.forEach { it.delete() }
    }

    /**
     * Inserts a deterministic [Recording] row into Room and optionally writes a deterministic
     * PCM WAV file under `files/recordings/` so [android.media.MediaPlayer] can play and seek
     * offline without codec flakiness.
     */
    fun seedRecording(
        title: String,
        createdAt: Long,
        durationMs: Long,
        fileName: String,
        transcript: String = "",
        writePlayableAudio: Boolean = false,
        sizeBytes: Long = 2_048L,
    ): Recording {
        val repo = repository()
        val actualSize =
            if (writePlayableAudio) {
                val file = requireNotNull(repo.newRecordingFile(fileName)) { "unsafe fixture filename: $fileName" }
                val seconds = ((durationMs + 999L) / 1_000L).coerceAtLeast(1L).toInt()
                writeDeterministicWav(file, seconds)
                file.length()
            } else {
                sizeBytes
            }
        val row =
            Recording(
                title = title,
                createdAt = createdAt,
                durationMs = durationMs,
                fileName = fileName,
                sizeBytes = actualSize,
                transcript = transcript,
            )
        val id = runBlocking { repo.upsert(row) }
        return row.copy(id = id)
    }

    fun writeDeterministicWav(
        file: File,
        durationSeconds: Int,
    ) {
        val totalSamples = WAV_SAMPLE_RATE * durationSeconds
        val dataSize = totalSamples * WAV_CHANNELS * (WAV_BITS_PER_SAMPLE / 8)
        val byteRate = WAV_SAMPLE_RATE * WAV_CHANNELS * (WAV_BITS_PER_SAMPLE / 8)
        val blockAlign = (WAV_CHANNELS * (WAV_BITS_PER_SAMPLE / 8)).toShort()

        val header = ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1.toShort()) // PCM
        header.putShort(WAV_CHANNELS.toShort())
        header.putInt(WAV_SAMPLE_RATE)
        header.putInt(byteRate)
        header.putShort(blockAlign)
        header.putShort(WAV_BITS_PER_SAMPLE.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)

        val pcm = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalSamples) {
            val sample = (sin(2.0 * PI * TONE_FREQUENCY_HZ * i / WAV_SAMPLE_RATE) * TONE_AMPLITUDE).toInt().toShort()
            pcm.putShort(sample)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            out.write(pcm.array())
        }
    }

    fun launchRecorder(): UiDevice {
        val device = device()
        grantAllRequestedPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        requireNotNull(intent).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertTrue(
            "recordings list never appeared; app may have crashed or blocked on a gate",
            pollUntil(TIMEOUT_MS, FAST_POLL_MS) {
                device.findObject(By.pkg(packageName).desc(START_RECORDING)) != null
            },
        )
        assertNull(
            "unexpected permission gate wall is showing after granting permissions",
            device.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        assertEquals(packageName, device.currentPackageName)
        return device
    }

    fun backgroundRecorder(device: UiDevice) {
        device.pressHome()
        val leftOnHomeKey =
            pollUntil(HOME_KEY_TIMEOUT_MS, FAST_POLL_MS) {
                device.currentPackageName != packageName
            }
        if (!leftOnHomeKey) {
            // Headless AVD snapshots with user_setup_complete=0 ignore KEYCODE_HOME in WindowManager;
            // launching CATEGORY_HOME directly brings the launcher forward and delivers ON_STOP.
            val homeIntent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            targetContext.startActivity(homeIntent)
        }
        assertTrue(
            "app never left foreground on Home press",
            pollUntil(TIMEOUT_MS, FAST_POLL_MS) {
                device.currentPackageName != packageName
            },
        )
    }

    fun bringRecorderToFront(device: UiDevice) {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        requireNotNull(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertTrue(
            "Recorder did not return to foreground",
            pollUntil(TIMEOUT_MS, FAST_POLL_MS) { device.currentPackageName == packageName },
        )
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
            } catch (_: RuntimeException) {
            }
        }
    }

    fun pollUntil(
        timeoutMs: Long = TIMEOUT_MS,
        pollMs: Long = POLL_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            SystemClock.sleep(pollMs)
        }
        clearAccessibilityCache()
        return condition()
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val selector = By.pkg(packageName).text(text)
        var found: UiObject2? = null
        pollUntil(timeoutMs, FAST_POLL_MS) {
            found = device.findObject(selector)
            found != null
        }
        assertNotNull("never appeared: $text", found)
        return requireNotNull(found)
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val selector = By.pkg(packageName).desc(desc)
        var found: UiObject2? = null
        pollUntil(timeoutMs, FAST_POLL_MS) {
            found = device.findObject(selector)
            found != null
        }
        if (found == null) {
            clearAccessibilityCache()
            val visibleDescs =
                device
                    .findObjects(By.pkg(packageName))
                    .mapNotNull { it.contentDescription }
                    .distinct()
            val visibleTexts =
                device
                    .findObjects(By.pkg(packageName))
                    .mapNotNull { it.text }
                    .filter { it.isNotBlank() }
                    .distinct()
            throw AssertionError(
                "never appeared desc: $desc (pkg=${device.currentPackageName}, descs=$visibleDescs, texts=$visibleTexts)",
            )
        }
        return requireNotNull(found)
    }

    fun waitAnyText(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (text in texts) {
                if (device.findObject(By.pkg(packageName).text(text)) != null) return text
            }
            SystemClock.sleep(FAST_POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun waitAnyDescOrText(
        device: UiDevice,
        vararg targets: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (target in targets) {
                if (
                    device.findObject(By.pkg(packageName).desc(target)) != null ||
                    device.findObject(By.pkg(packageName).text(target)) != null
                ) {
                    return target
                }
            }
            SystemClock.sleep(FAST_POLL_MS)
        }
        throw AssertionError("none appeared: ${targets.joinToString()}")
    }

    fun clickText(
        device: UiDevice,
        text: String,
        settleMs: Long = CLICK_SETTLE_MS,
    ) {
        val obj = scrollToText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        if (settleMs > 0L) SystemClock.sleep(settleMs)
    }

    fun scrollToText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val selector = By.pkg(packageName).text(text)
        clearAccessibilityCache()
        device.findObject(selector)?.let { return it }
        repeat(MAX_SCROLLS) {
            swipeVertical(device, SCROLL_DOWN_FROM, SCROLL_DOWN_TO)
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
        }
        repeat(MAX_SCROLLS) {
            swipeVertical(device, SCROLL_UP_FROM, SCROLL_UP_TO)
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
        }
        return waitText(device, text, timeoutMs)
    }

    fun scrollToDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val selector = By.pkg(packageName).desc(desc)
        clearAccessibilityCache()
        device.findObject(selector)?.let { return it }
        repeat(MAX_SCROLLS) {
            swipeVertical(device, SCROLL_DOWN_FROM, SCROLL_DOWN_TO)
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
        }
        repeat(MAX_SCROLLS) {
            swipeVertical(device, SCROLL_UP_FROM, SCROLL_UP_TO)
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
        }
        return waitDesc(device, desc, timeoutMs)
    }

    private fun swipeVertical(
        device: UiDevice,
        fromFraction: Double,
        toFraction: Double,
    ) {
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * fromFraction).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * toFraction).toInt(),
            SCROLL_STEPS,
        )
        SystemClock.sleep(CLICK_SETTLE_MS)
    }

    fun findInDialog(
        device: UiDevice,
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val title = waitText(device, dialogTitle, timeoutMs)
        var node = title.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button $buttonText not inside $dialogTitle dialog")
            findByExactText(current, buttonText)?.let { return it }
            node = current.parent
        }
        throw AssertionError("button $buttonText not inside $dialogTitle dialog")
    }

    fun findEditTextInDialog(
        device: UiDevice,
        dialogTitle: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val title = waitText(device, dialogTitle, timeoutMs)
        var node = title.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("EditText not inside $dialogTitle dialog")
            findByClassName(current, EDIT_TEXT_CLASS)?.let { return it }
            node = current.parent
        }
        throw AssertionError("EditText not inside $dialogTitle dialog")
    }

    fun clickDialogButton(
        device: UiDevice,
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val button = findInDialog(device, dialogTitle, buttonText, timeoutMs)
        button.click()
        SystemClock.sleep(CLICK_SETTLE_MS)
    }

    fun isNodeOrClickableAncestorEnabled(node: UiObject2): Boolean {
        var current: UiObject2? = node
        repeat(3) {
            val candidate = current ?: return true
            if (!candidate.isEnabled) return false
            if (candidate.isClickable) return candidate.isEnabled
            current = candidate.parent
        }
        return node.isEnabled
    }

    fun setSearchQuery(
        device: UiDevice,
        query: String,
    ) {
        val selector = By.pkg(packageName).clazz(EDIT_TEXT_CLASS)
        var fields: List<UiObject2> = emptyList()
        pollUntil(TIMEOUT_MS, FAST_POLL_MS) {
            fields = device.findObjects(selector)
            fields.isNotEmpty()
        }
        assertTrue("no search field on recordings list", fields.isNotEmpty())
        val field = fields[0]
        field.click()
        field.setText(query)
        SystemClock.sleep(CLICK_SETTLE_MS)
    }

    fun clearSearchViaCloseButton(device: UiDevice) {
        val close = waitDesc(device, CLOSE_DESC)
        close.click()
        assertTrue(
            "search clear button did not disappear after tapping Close",
            pollUntil(TIMEOUT_MS, FAST_POLL_MS) { device.findObject(By.pkg(packageName).desc(CLOSE_DESC)) == null },
        )
    }

    fun clearSearchViaBack(device: UiDevice) {
        // First Back(s) may dismiss the IME (especially on a cold/slow Gboard launch);
        // the next Back hits RecordingsListPage's BackHandler and clears the query.
        val closeSelector = By.pkg(packageName).desc(CLOSE_DESC)
        repeat(MAX_BACK_CLEAR_ATTEMPTS) {
            clearAccessibilityCache()
            if (device.findObject(closeSelector) == null) {
                assertEquals(packageName, device.currentPackageName)
                return
            }
            device.pressBack()
            if (pollUntil(BACK_SETTLE_MS, FAST_POLL_MS) { device.findObject(closeSelector) == null }) {
                assertEquals(packageName, device.currentPackageName)
                return
            }
        }
        assertTrue(
            "search query was not cleared via Back",
            pollUntil(TIMEOUT_MS, FAST_POLL_MS) { device.findObject(closeSelector) == null },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    fun recordTake(
        device: UiDevice,
        durationMs: Long = RECORD_MS,
    ) {
        waitDesc(device, START_RECORDING).click()
        waitDesc(device, STOP_RECORDING)
        waitText(device, RECORDING_STATUS)
        assertTrue(
            "live elapsed time description never appeared while recording",
            pollUntil(SHORT_TIMEOUT_MS, FAST_POLL_MS) {
                device.findObject(By.pkg(packageName).descContains(ELAPSED_PREFIX)) != null
            },
        )
        SystemClock.sleep(durationMs)
        waitDesc(device, STOP_RECORDING).click()
        waitDesc(device, START_RECORDING)
        assertTrue(
            "active recording card did not disappear after Stop",
            pollUntil(TIMEOUT_MS, FAST_POLL_MS) {
                device.findObject(By.pkg(packageName).text(RECORDING_STATUS)) == null
            },
        )
    }

    fun openRecording(
        device: UiDevice,
        title: String,
    ) {
        clickText(device, title)
        waitDesc(device, SHARE_RECORDING)
    }

    fun renameFromDetail(
        device: UiDevice,
        newTitle: String,
    ) {
        clickText(device, RENAME)
        val field = findEditTextInDialog(device, RENAME_TITLE)
        field.click()
        field.setText(newTitle)
        clickDialogButton(device, RENAME_TITLE, SAVE)
        assertTrue(
            "rename dialog did not dismiss after Save",
            pollUntil(TIMEOUT_MS, FAST_POLL_MS) { device.findObject(By.text(RENAME_TITLE)) == null },
        )
    }

    fun deleteRecordingFromDetail(device: UiDevice) {
        clickText(device, DELETE)
        clickDialogButton(device, DELETE_TITLE, DELETE)
        waitDesc(device, START_RECORDING)
    }

    fun waitForPlayButtonReadyOrFailed(device: UiDevice): Boolean {
        var ready = false
        val playSelector = By.pkg(packageName).desc(PLAY_RECORDING)
        val settled =
            pollUntil(TIMEOUT_MS, FAST_POLL_MS) {
                val play = device.findObject(playSelector)
                if (play != null && isNodeOrClickableAncestorEnabled(play)) {
                    ready = true
                    true
                } else {
                    device.findObject(By.pkg(packageName).text(PLAYBACK_FAILED)) != null
                }
            }
        assertTrue("player neither prepared Play button nor reported Playback failed", settled)
        return ready
    }

    fun hasNonZeroDurationRow(device: UiDevice): Boolean =
        device.findObjects(By.textContains(DURATION_SEPARATOR)).any { obj ->
            NON_ZERO_DURATION.containsMatchIn(obj.text.orEmpty())
        }

    fun assertAudioTrackPresent(file: File) {
        assertTrue("audio file missing: ${file.absolutePath}", file.isFile)
        assertTrue("audio file empty: ${file.absolutePath}", file.length() > 0L)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val hasAudio =
                (0 until extractor.trackCount).any { idx ->
                    extractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                }
            assertTrue("expected an audio track in ${file.name}", hasAudio)
        } finally {
            extractor.release()
        }
    }

    private fun findByExactText(
        root: UiObject2,
        text: String,
    ): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) return node
            queue.addAll(node.children)
        }
        return null
    }

    private fun findByClassName(
        root: UiObject2,
        className: String,
    ): UiObject2? {
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.className == className) return node
            queue.addAll(node.children)
        }
        return null
    }
}
