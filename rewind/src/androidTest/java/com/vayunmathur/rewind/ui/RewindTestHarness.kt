package com.vayunmathur.rewind.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.library.wearlink.rewind.WearRewindLog
import com.vayunmathur.rewind.data.RewindPrefs
import com.vayunmathur.rewind.data.RewindRepository
import com.vayunmathur.rewind.data.Segment
import com.vayunmathur.rewind.data.WearRewindStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import java.time.LocalDate

/**
 * Shared deterministic fixtures and UiAutomator helpers for Rewind instrumented E2E tests.
 *
 * Uses UiDevice polling rather than compose-test rules because Compose's Espresso idle-sync
 * reflects on hidden InputManager APIs removed in API 37.
 */
internal object RewindTestHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val POLL_MS = 200L

    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val MIC_PERMISSION_TEXT = "Microphone permission required"
    const val SEARCH_PLACEHOLDER = "Search"
    const val CLOSE_DESCRIPTION = "Close"
    const val WATCH_LOGS_LABEL = "Watch logs"
    const val EMPTY_TITLE = "No transcripts yet"
    const val EMPTY_HINT = "Start listening on your watch"
    const val NO_MATCHING_TITLE = "No matching transcripts"
    const val NO_WATCH_LOGS_TEXT = "No watch logs yet"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    const val DAY_MS = 86_400_000L
    const val EPOCH_DAY_OLDER = 20_750L
    const val EPOCH_DAY_NEWER = 20_751L

    val DATE_OLDER: String = LocalDate.ofEpochDay(EPOCH_DAY_OLDER).toString()
    val DATE_NEWER: String = LocalDate.ofEpochDay(EPOCH_DAY_NEWER).toString()

    // Fixed UTC timestamps: Journal.group buckets by floorDiv(startedAt, 86_400_000L), so these
    // always resolve to EPOCH_DAY_OLDER / EPOCH_DAY_NEWER regardless of device timezone.
    const val DAY_OLDER_BASE_MS = EPOCH_DAY_OLDER * DAY_MS + 36_000_000L
    const val DAY_NEWER_BASE_MS = EPOCH_DAY_NEWER * DAY_MS + 32_400_000L

    const val SEG_NEWER_C1_S1_TEXT = "Let us review the quarterly roadmap before noon."
    const val SEG_NEWER_C1_S2_TEXT = "Sounds good, I brought espresso for the team."
    const val SEG_NEWER_C2_S3_TEXT = "Design signoff is ready for the autumn release."
    const val SEG_OLDER_C1_S1_TEXT = "Pick up almonds and oat milk from the grocery list."
    const val SEG_OLDER_C1_S2_TEXT = "Remember to grab fresh sourdough as well."

    const val LOG_TAG_START = "CaptureStart"
    const val LOG_TAG_SEGMENT = "CaptureSegment"
    const val LOG_TAG_HEARTBEAT = "CaptureHeartbeat"
    const val LOG_MSG_START = "engine start battery=92"
    const val LOG_MSG_SEGMENT = "segment speaker=Speaker 1 chars=48 battery=90"
    const val LOG_MSG_HEARTBEAT = "heartbeat segments=3 battery=88"

    private const val WATCH_LOGS_FILE = "rewind-watch-logs.json"

    private val json = Json { ignoreUnknownKeys = true }

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    private val RUNTIME_PERMISSIONS =
        arrayOf(
            "android.permission.RECORD_AUDIO",
            "android.permission.POST_NOTIFICATIONS",
        )

    fun seededMultiDaySegments(): List<Segment> =
        listOf(
            Segment(
                syncId = "sync-newer-1",
                startedAt = DAY_NEWER_BASE_MS + 1_000L,
                text = SEG_NEWER_C1_S1_TEXT,
                speaker = "Speaker 1",
                conversationId = "conversation-newer-0",
            ),
            Segment(
                syncId = "sync-newer-2",
                startedAt = DAY_NEWER_BASE_MS + 12_000L,
                text = SEG_NEWER_C1_S2_TEXT,
                speaker = "Speaker 2",
                conversationId = "conversation-newer-0",
            ),
            Segment(
                syncId = "sync-newer-3",
                startedAt = DAY_NEWER_BASE_MS + 180_000L,
                text = SEG_NEWER_C2_S3_TEXT,
                speaker = "Speaker 3",
                conversationId = "conversation-newer-1",
            ),
            Segment(
                syncId = "sync-older-1",
                startedAt = DAY_OLDER_BASE_MS + 5_000L,
                text = SEG_OLDER_C1_S1_TEXT,
                speaker = "Speaker 1",
                conversationId = "conversation-older-0",
            ),
            Segment(
                syncId = "sync-older-2",
                startedAt = DAY_OLDER_BASE_MS + 18_000L,
                text = SEG_OLDER_C1_S2_TEXT,
                speaker = "Speaker 2",
                conversationId = "conversation-older-0",
            ),
        )

    fun seededWatchLogs(): List<WearRewindLog> =
        listOf(
            WearRewindLog(
                atMillis = DAY_NEWER_BASE_MS + 1_000L,
                tag = LOG_TAG_START,
                message = LOG_MSG_START,
            ),
            WearRewindLog(
                atMillis = DAY_NEWER_BASE_MS + 2_000L,
                tag = LOG_TAG_SEGMENT,
                message = LOG_MSG_SEGMENT,
            ),
            WearRewindLog(
                atMillis = DAY_NEWER_BASE_MS + 3_000L,
                tag = LOG_TAG_HEARTBEAT,
                message = LOG_MSG_HEARTBEAT,
            ),
        )

    fun resetState(context: Context) {
        val app = context.applicationContext
        runBlocking {
            RewindRepository.get(app).clear()
            RewindPrefs.get(app).setEnabled(false)
        }
        WearRewindStore.get(app).clear()
        File(app.filesDir, WATCH_LOGS_FILE).delete()
    }

    fun seedSegments(
        context: Context,
        segments: List<Segment>,
    ) {
        val app = context.applicationContext
        val repo = RewindRepository.get(app)
        runBlocking {
            for (segment in segments) {
                repo.add(segment)
            }
            val stored = repo.segments.first()
            assertTrue(
                "expected at least ${segments.distinctBy { it.syncId }.size} seeded segments, got ${stored.size}",
                stored.size >= segments.distinctBy { it.syncId }.size,
            )
        }
    }

    fun writeWatchLogs(
        context: Context,
        logs: List<WearRewindLog>,
    ) {
        val file = File(context.applicationContext.filesDir, WATCH_LOGS_FILE)
        file.writeText(json.encodeToString(logs))
    }

    fun writeRawWatchLogs(
        context: Context,
        rawContent: String,
    ) {
        val file = File(context.applicationContext.filesDir, WATCH_LOGS_FILE)
        file.writeText(rawContent)
    }

    fun grantAllRequestedPermissions(
        instrumentation: Instrumentation,
        context: Context,
    ) {
        val uiAutomation = instrumentation.uiAutomation
        val packageManager = context.packageManager
        val packageName = context.packageName
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            execShellQuietly(uiAutomation, "pm grant $packageName $permission")
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            execShellQuietly(uiAutomation, command.format(packageName))
        }
    }

    /**
     * Wraps [base] so every runtime permission check returns [PackageManager.PERMISSION_DENIED]
     * without invoking `pm revoke` (which triggers Android's `killUid` and kills the shared
     * instrumentation process).
     */
    fun deniedRuntimePermissionsContext(base: Context): Context =
        object : ContextWrapper(base) {
            override fun checkPermission(
                permission: String,
                pid: Int,
                uid: Int,
            ): Int =
                if (permission in RUNTIME_PERMISSIONS) {
                    PackageManager.PERMISSION_DENIED
                } else {
                    super.checkPermission(permission, pid, uid)
                }

            override fun checkSelfPermission(permission: String): Int =
                if (permission in RUNTIME_PERMISSIONS) {
                    PackageManager.PERMISSION_DENIED
                } else {
                    super.checkSelfPermission(permission)
                }
        }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    fun pollObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.elapsedRealtime() >= deadline) return null
            SystemClock.sleep(POLL_MS)
        }
    }

    fun pollObjects(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): List<UiObject2> {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            clearA11yCache()
            val found = device.findObjects(selector)
            if (found.isNotEmpty()) return found
            if (SystemClock.elapsedRealtime() >= deadline) return emptyList()
            SystemClock.sleep(POLL_MS)
        }
    }

    fun launchJournal(
        instrumentation: Instrumentation,
        device: UiDevice,
        context: Context,
        grantPermissions: Boolean = true,
    ) {
        val packageName = context.packageName
        if (grantPermissions) {
            grantAllRequestedPermissions(instrumentation, context)
        }
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        assertNull(
            "permission gate is showing; phone Rewind must not gate on permissions",
            pollObject(device, By.text(PERMISSION_GATE_TITLE), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "journal screen never appeared; app may have crashed or stayed on Loading",
            pollObject(device, By.text(WATCH_LOGS_LABEL), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.text(text), timeoutMs)
        assertNotNull("text never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = pollObject(device, By.textContains(text), timeoutMs)
        assertNotNull("text (contains) never appeared: $text", obj)
        return obj!!
    }

    fun clickText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        val obj = waitText(device, text, timeoutMs)
        val clickable = pollObject(device, By.clickable(true).hasDescendant(By.text(text)), 2_000L)
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
    }

    fun setSearchQuery(
        device: UiDevice,
        query: String,
    ) {
        val fields = pollObjects(device, By.clazz(EDIT_TEXT_CLASS), CONTENT_TIMEOUT_MS)
        assertTrue("expected at least one search EditText", fields.isNotEmpty())
        fields[0].click()
        fields[0].setText(query)
    }

    fun clearSearchQuery(device: UiDevice) {
        val closeButton =
            pollObject(device, By.clickable(true).hasDescendant(By.desc(CLOSE_DESCRIPTION)), SHORT_TIMEOUT_MS)
                ?: pollObject(device, By.desc(CLOSE_DESCRIPTION), SHORT_TIMEOUT_MS)
        if (closeButton != null) {
            closeButton.click()
        } else {
            val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
            assertTrue("could not clear search: no Close icon or EditText found", fields.isNotEmpty())
            fields[0].click()
            fields[0].setText("")
        }
    }

    fun pollUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            clearA11yCache()
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        return condition()
    }

    private fun execShellQuietly(
        uiAutomation: UiAutomation,
        command: String,
    ) {
        try {
            uiAutomation.executeShellCommand(command).close()
        } catch (_: SecurityException) {
            // Permission or appop is not shell-modifiable on this release.
        } catch (_: IOException) {
            // Shell pipe failed; downstream assertions verify required state.
        }
    }
}
