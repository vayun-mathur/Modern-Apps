package com.vayunmathur.backup.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vayunmathur.backup.data.BackupConfig
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.backup.domain.crypto.Bip39
import com.vayunmathur.backup.platform.FileBackupWorker
import com.vayunmathur.backup.platform.crypto.KeyManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

/**
 * Shared instrumentation harness for `:backup` UI and device E2E tests.
 *
 * Uses [SystemClock.uptimeMillis] for all wait deadlines, launches `MainActivity`
 * explicitly (Backup intentionally declares no `MAIN/LAUNCHER` intent filter), and
 * isolates every test by finishing live activities and clearing [BackupConfig],
 * [KeyManager], and [FileBackupWorker] schedules before and after each run.
 */
internal class BackupTestHarness {
    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName

    fun resetAppState() {
        finishAllActivities()
        FileBackupWorker.cancel(targetContext)
        runBlocking { BackupConfig(targetContext).clear() }
        KeyManager(targetContext).clear()
        targetContext
            .getSharedPreferences(KEY_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        targetContext.getExternalFilesDir(null)?.let { root ->
            File(root, RESTORE_DIR_NAME).deleteRecursively()
        }
    }

    fun finishAllActivities() {
        val activeStages =
            listOf(
                Stage.PRE_ON_CREATE,
                Stage.CREATED,
                Stage.STARTED,
                Stage.RESUMED,
                Stage.PAUSED,
                Stage.STOPPED,
            )
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            for (stage in activeStages) {
                for (activity in monitor.getActivitiesInStage(stage)) {
                    if (!activity.isFinishing) {
                        activity.finish()
                    }
                }
            }
        }
        val deadline = SystemClock.uptimeMillis() + FINISH_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            var remaining = 0
            instrumentation.runOnMainSync {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                val live = mutableSetOf<Activity>()
                for (stage in listOf(Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED, Stage.STOPPED)) {
                    live.addAll(monitor.getActivitiesInStage(stage))
                }
                remaining = live.size
            }
            if (remaining == 0) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
    }

    fun seedMasterKey(mnemonic: String = VALID_MNEMONIC_PRIMARY) {
        val words = mnemonic.trim().lowercase(Locale.ROOT).split(Regex("\\s+"))
        KeyManager(targetContext).storeSeed(Bip39.mnemonicToSeed(words))
    }

    fun seedOnboardedWebDav(
        url: String = TEST_WEBDAV_URL,
        user: String = TEST_WEBDAV_USER,
        password: String = TEST_WEBDAV_PASS,
        appBackupEnabled: Boolean = false,
        fileBackupEnabled: Boolean = false,
        lastRun: Long = 0L,
        mnemonic: String = VALID_MNEMONIC_PRIMARY,
    ) {
        seedMasterKey(mnemonic)
        runBlocking {
            val config = BackupConfig(targetContext)
            config.setWebDavBackend(url, user, password)
            config.setAppBackupEnabled(appBackupEnabled)
            config.setFileBackupEnabled(fileBackupEnabled)
            config.setLastRun(lastRun)
        }
    }

    fun seedOnboardedSaf(
        treeUri: String = TEST_SAF_URI,
        appBackupEnabled: Boolean = false,
        fileBackupEnabled: Boolean = false,
        lastRun: Long = 0L,
        mnemonic: String = VALID_MNEMONIC_PRIMARY,
    ) {
        seedMasterKey(mnemonic)
        runBlocking {
            val config = BackupConfig(targetContext)
            config.setSafBackend(treeUri)
            config.setAppBackupEnabled(appBackupEnabled)
            config.setFileBackupEnabled(fileBackupEnabled)
            config.setLastRun(lastRun)
        }
    }

    fun grantAllRequestedPermissions() {
        val uiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
                // Non-runtime / privileged permissions stay inert when sideloaded.
            } catch (_: IOException) {
                // Shell pipe failed; subsequent assertions catch any blocked gate.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
                // Appop missing on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    fun launchMainActivity() {
        grantAllRequestedPermissions()
        val intent =
            Intent()
                .setComponent(ComponentName(packageName, MAIN_ACTIVITY))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertTrue(
            "backup window never reached foreground",
            device.wait(Until.hasObject(By.pkg(packageName).depth(0)), TIMEOUT_MS),
        )
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
    }

    private fun clearCache() {
        instrumentation.uiAutomation.clearCache()
    }

    private fun findObjectFresh(selector: BySelector): UiObject2? {
        clearCache()
        return try {
            device.findObject(selector)
        } catch (_: StaleObjectException) {
            null
        }
    }

    private fun waitSelector(
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            findObjectFresh(selector)?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return findObjectFresh(selector)
    }

    fun waitUntil(
        timeoutMs: Long = TIMEOUT_MS,
        description: String,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearCache()
            val met =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (met) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearCache()
        assertTrue("timed out waiting for: $description", condition())
    }

    fun waitText(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitSelector(By.text(text), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitSelector(By.textContains(text), timeoutMs)
        assertNotNull("never appeared (contains): $text", obj)
        return obj!!
    }

    fun waitAny(
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearCache()
            for (text in texts) {
                if (device.findObject(By.text(text)) != null) return text
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun assertTextAbsent(
        text: String,
        timeoutMs: Long = ABSENT_TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val found = findObjectFresh(By.text(text))
            assertNull("expected absent but found: $text", found)
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        assertNull("expected absent but found: $text", findObjectFresh(By.text(text)))
    }

    fun swipeUp() {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * SWIPE_LOW_RATIO).toInt()
        val endY = (device.displayHeight * SWIPE_HIGH_RATIO).toInt()
        device.swipe(x, startY, x, endY, SWIPE_STEPS)
        SystemClock.sleep(SETTLE_MS)
        clearCache()
    }

    fun swipeDown() {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * SWIPE_HIGH_RATIO).toInt()
        val endY = (device.displayHeight * SWIPE_LOW_RATIO).toInt()
        device.swipe(x, startY, x, endY, SWIPE_STEPS)
        SystemClock.sleep(SETTLE_MS)
        clearCache()
    }

    fun scrollToTop() {
        repeat(MAX_SCROLL_ATTEMPTS) { swipeDown() }
    }

    /**
     * Scrolls down then up if needed so nodes above OR below the current viewport
     * (such as top banners after interacting with bottom cards) are reliably found.
     */
    fun scrollToText(
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): UiObject2 {
        findObjectFresh(By.text(text))?.let { return it }
        repeat(MAX_SCROLL_ATTEMPTS) {
            swipeUp()
            findObjectFresh(By.text(text))?.let { return it }
        }
        repeat(MAX_SCROLL_ATTEMPTS + 2) {
            swipeDown()
            findObjectFresh(By.text(text))?.let { return it }
        }
        return waitText(text, timeoutMs)
    }

    fun scrollToTextContains(
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): UiObject2 {
        findObjectFresh(By.textContains(text))?.let { return it }
        repeat(MAX_SCROLL_ATTEMPTS) {
            swipeUp()
            findObjectFresh(By.textContains(text))?.let { return it }
        }
        repeat(MAX_SCROLL_ATTEMPTS + 2) {
            swipeDown()
            findObjectFresh(By.textContains(text))?.let { return it }
        }
        return waitTextContains(text, timeoutMs)
    }

    fun centerNodeInViewport(text: String) {
        val margin = (device.displayHeight * VIEWPORT_MARGIN_RATIO).toInt()
        repeat(MAX_CENTER_ATTEMPTS) {
            val node = findObjectFresh(By.text(text)) ?: return
            val centerY =
                try {
                    node.visibleBounds.centerY()
                } catch (_: StaleObjectException) {
                    return@repeat
                }
            if (centerY in margin until (device.displayHeight - margin)) return
            if (centerY >= device.displayHeight - margin) {
                swipeUp()
            } else {
                swipeDown()
            }
        }
    }

    private fun nearestClickable(node: UiObject2): UiObject2? {
        var cur: UiObject2? = node
        repeat(6) {
            val c = cur ?: return null
            if (c.isClickable) return c
            cur = c.parent
        }
        return null
    }

    fun clickText(text: String) {
        scrollToText(text)
        centerNodeInViewport(text)
        val node = waitText(text, SHORT_TIMEOUT_MS)
        val clickable = nearestClickable(node)
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = node.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        SystemClock.sleep(CLICK_SETTLE_MS)
        clearCache()
    }

    fun isButtonEnabled(text: String): Boolean {
        scrollToText(text)
        val node = waitText(text, SHORT_TIMEOUT_MS)
        var cur: UiObject2? = node
        repeat(6) {
            val c = cur ?: return true
            if (!c.isEnabled) return false
            if (c.isClickable) return true
            cur = c.parent
        }
        return true
    }

    fun isToggleChecked(label: String): Boolean {
        scrollToText(label)
        val node = waitText(label, SHORT_TIMEOUT_MS)
        var cur: UiObject2? = node
        repeat(6) {
            val c = cur ?: return@repeat
            if (c.isCheckable) return c.isChecked
            cur = c.parent
        }
        val checkableAncestor = findObjectFresh(By.checkable(true).hasDescendant(By.text(label)))
        assertNotNull("toggle node for '$label' is not checkable", checkableAncestor)
        return checkableAncestor!!.isChecked
    }

    fun fillLabeledField(
        label: String,
        value: String,
    ) {
        scrollToText(label)
        centerNodeInViewport(label)
        val field = findEditFieldForLabel(label)
        assertNotNull("could not locate EditText for label: $label", field)
        field!!.click()
        SystemClock.sleep(INPUT_SETTLE_MS)
        // Re-query after focus in case Compose recomposed the OutlinedTextField node.
        val focusedField = findEditFieldForLabel(label) ?: field
        focusedField.text = value
        SystemClock.sleep(INPUT_SETTLE_MS)
        dismissImeIfShown()
        clearCache()
    }

    private fun findEditFieldForLabel(label: String): UiObject2? {
        clearCache()
        device.findObject(By.clazz(EDIT_TEXT).hasDescendant(By.text(label)))?.let { return it }
        device.findObject(By.clazz(EDIT_TEXT).text(label))?.let { return it }
        val labelNode = device.findObject(By.text(label)) ?: return null
        val labelBounds = labelNode.visibleBounds
        val fields = device.findObjects(By.clazz(EDIT_TEXT)).orEmpty()
        val containing =
            fields.firstOrNull {
                it.visibleBounds.contains(labelBounds.centerX(), labelBounds.centerY())
            }
        if (containing != null) return containing
        return fields.minByOrNull { abs(it.visibleBounds.centerY() - labelBounds.centerY()) }
    }

    fun dismissImeIfShown() {
        if (isSoftKeyboardVisible()) {
            device.pressBack()
            SystemClock.sleep(SETTLE_MS)
        }
    }

    private fun isSoftKeyboardVisible(): Boolean {
        val output =
            try {
                instrumentation.uiAutomation
                    .executeShellCommand("dumpsys input_method")
                    .use { pfd ->
                        pfd.fileDescriptor.let {
                            java.io
                                .FileInputStream(it)
                                .bufferedReader()
                                .readText()
                        }
                    }
            } catch (_: IOException) {
                return false
            }
        return output.contains("mInputShown=true")
    }

    fun parseNumberedRecoveryWords(): List<String> {
        val node = scrollToTextContains("1. ")
        val lines =
            node.text
                .orEmpty()
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        assertEquals("expected 12 numbered recovery lines, got: $lines", Bip39.WORD_COUNT, lines.size)
        return lines.mapIndexed { index, line ->
            val prefix = "${index + 1}. "
            assertTrue("line ${index + 1} missing prefix '$prefix': $line", line.startsWith(prefix))
            line.removePrefix(prefix).trim()
        }
    }

    fun readSettings(): BackupSettings = runBlocking { BackupConfig(targetContext).settings.first() }

    fun waitForSettings(
        description: String,
        timeoutMs: Long = TIMEOUT_MS,
        predicate: (BackupSettings) -> Boolean,
    ): BackupSettings {
        var latest = readSettings()
        waitUntil(timeoutMs = timeoutMs, description = description) {
            latest = readSettings()
            predicate(latest)
        }
        return latest
    }

    fun waitForWorkerScheduled(
        scheduled: Boolean,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        waitUntil(
            timeoutMs = timeoutMs,
            description = "FileBackupWorker scheduled=$scheduled",
        ) {
            val infos =
                WorkManager
                    .getInstance(targetContext)
                    .getWorkInfosForUniqueWork(FileBackupWorker.WORK_NAME)
                    .get()
            val hasActive =
                infos.any {
                    it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING
                }
            hasActive == scheduled
        }
    }

    /**
     * Triggers `"Choose folder"` and either cancels the external SAF picker via Back
     * or verifies the graceful unavailable-picker error on minimal headless images.
     */
    fun exerciseChooseFolderCancel(expectedReturnTitle: String) {
        clickText("Choose folder")
        val deadline = SystemClock.uptimeMillis() + FOLDER_PICKER_TIMEOUT_MS
        var leftApp = false
        while (SystemClock.uptimeMillis() < deadline) {
            if (device.currentPackageName != packageName) {
                leftApp = true
                break
            }
            if (device.findObject(By.text(ERROR_NO_FOLDER_PICKER)) != null) {
                break
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        if (leftApp) {
            repeat(MAX_BACK_PRESSES) {
                if (device.currentPackageName == packageName) return@repeat
                device.pressBack()
                SystemClock.sleep(CLICK_SETTLE_MS)
            }
            assertEquals(
                "failed to return to backup after cancelling folder picker",
                packageName,
                device.currentPackageName,
            )
            waitText(expectedReturnTitle)
        } else {
            scrollToText(ERROR_NO_FOLDER_PICKER)
        }
    }

    companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_TIMEOUT_MS = 5_000L
        const val GATE_TIMEOUT_MS = 3_000L
        const val ABSENT_TIMEOUT_MS = 1_500L
        const val FOLDER_PICKER_TIMEOUT_MS = 6_000L
        const val FINISH_TIMEOUT_MS = 5_000L
        const val POLL_INTERVAL_MS = 150L
        const val SETTLE_MS = 350L
        const val INPUT_SETTLE_MS = 250L
        const val CLICK_SETTLE_MS = 500L
        const val CLICK_LOOKUP_MS = 2_000L
        const val SWIPE_STEPS = 20
        const val MAX_SCROLL_ATTEMPTS = 7
        const val MAX_CENTER_ATTEMPTS = 6
        const val MAX_BACK_PRESSES = 3
        const val SWIPE_LOW_RATIO = 0.78
        const val SWIPE_HIGH_RATIO = 0.25
        const val VIEWPORT_MARGIN_RATIO = 0.18

        const val MAIN_ACTIVITY = "com.vayunmathur.backup.MainActivity"
        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        const val KEY_PREFS_NAME = "backup_secure_prefs"
        const val RESTORE_DIR_NAME = "BackupRestore"
        const val ERROR_NO_FOLDER_PICKER = "No folder picker available on this device"

        /** Deterministic BIP-39 12-word vector (all-zero 128-bit entropy + valid checksum). */
        const val VALID_MNEMONIC_PRIMARY =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

        /** Second deterministic BIP-39 12-word vector with mixed case and extra whitespace. */
        const val VALID_MNEMONIC_MIXED_CASE =
            "  LEGAL WINNER thank year wave sausage worth useful legal winner thank YELLOW  "

        /** 12 valid wordlist entries whose checksum is intentionally wrong. */
        const val INVALID_CHECKSUM_MNEMONIC =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon"

        /** Deterministic fixed timestamp (2023-11-14T22:13:20Z) for seeded last-run display. */
        const val FIXED_LAST_RUN_MILLIS = 1_700_000_000_000L

        const val TEST_WEBDAV_URL = "https://dav.example.invalid/backup"
        const val TEST_WEBDAV_URL_ALT = "https://cloud.example.invalid/remote.php/dav"
        const val TEST_UNREACHABLE_LOCAL_WEBDAV_URL = "https://127.0.0.1:9/dav"
        const val TEST_WEBDAV_USER = "alice"
        const val TEST_WEBDAV_PASS = "secret"
        const val TEST_SAF_URI = "content://com.android.externalstorage.documents/tree/primary%3AMyBackups"
        const val TEST_SAF_FALLBACK_URI = "content://com.android.externalstorage.documents/tree/primary%3A"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
