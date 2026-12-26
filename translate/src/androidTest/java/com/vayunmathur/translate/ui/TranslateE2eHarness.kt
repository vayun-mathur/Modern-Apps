package com.vayunmathur.translate.ui

import android.app.Instrumentation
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
import com.vayunmathur.translate.domain.Language
import com.vayunmathur.translate.domain.Languages
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import kotlin.math.abs

/**
 * Shared UiAutomator E2E harness for `:translate`.
 *
 * Uses UiDevice polling instead of Compose Espresso idle-sync, because Compose
 * Espresso reflects on hidden `InputManager` APIs removed on current Android
 * releases. All polling deadlines use monotonic [SystemClock.uptimeMillis] and
 * all fixtures are fixed constants.
 */
internal class TranslateE2eHarness {
    val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val targetContext: Context = instrumentation.targetContext
    val packageName: String = targetContext.packageName
    private val state = TranslateE2eState(targetContext)

    fun grantAllPermissions() {
        val uiAutomation = instrumentation.uiAutomation
        val info =
            try {
                targetContext.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            execShellQuiet("pm grant $packageName $permission", uiAutomation)
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            execShellQuiet(command.format(packageName), uiAutomation)
        }
    }

    /**
     * Wraps [base] so permission checks for [deniedPermissions] return
     * [PackageManager.PERMISSION_DENIED] without calling `pm revoke` (which
     * triggers Android's `killUid` and kills the shared instrumentation process).
     */
    fun deniedPermissionContext(
        base: Context,
        vararg deniedPermissions: String,
    ): Context {
        val denied = deniedPermissions.toSet()
        return object : ContextWrapper(base) {
            override fun checkPermission(
                permission: String,
                pid: Int,
                uid: Int,
            ): Int =
                if (permission in denied) {
                    PackageManager.PERMISSION_DENIED
                } else {
                    super.checkPermission(permission, pid, uid)
                }

            override fun checkSelfPermission(permission: String): Int =
                if (permission in denied) {
                    PackageManager.PERMISSION_DENIED
                } else {
                    super.checkSelfPermission(permission)
                }
        }
    }

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    fun pollObject(
        selector: BySelector,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearA11yCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_MS)
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): UiObject2? = pollObject(By.text(text), timeoutMs)

    fun waitDesc(
        desc: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): UiObject2? = pollObject(By.pkg(packageName).desc(desc), timeoutMs)

    fun findDesc(desc: String): UiObject2? {
        clearA11yCache()
        return device.findObject(By.pkg(packageName).desc(desc))
    }

    /**
     * Material3 Button/IconButton places `enabled=false` on the clickable
     * ancestor container rather than the inner Text or contentDescription node.
     */
    fun isControlEnabled(node: UiObject2): Boolean {
        var current: UiObject2? = node
        while (current != null) {
            if (current.isClickable || !current.isEnabled) {
                return current.isEnabled
            }
            current = current.parent
        }
        return node.isEnabled
    }

    fun nodeText(node: UiObject2): String {
        node.text?.takeIf { it.isNotBlank() }?.let { return it }
        return node
            .findObjects(By.clazz(TEXT_VIEW_CLASS))
            .orEmpty()
            .mapNotNull { it.text?.trim()?.takeIf(String::isNotBlank) }
            .joinToString("\n")
    }

    fun hasRealModelFiles(): Boolean = state.hasRealModelFiles()

    fun prepareGatePass() = state.prepareGatePass()

    fun prepareModelAbsent() = state.prepareModelAbsent()

    fun cleanup() = state.cleanup()

    fun resetLanguages(
        source: String = Languages.AUTO.code,
        target: String = DEFAULT_TARGET_CODE,
    ) = state.resetLanguages(source, target)

    fun clearAllHistory() = state.clearAllHistory()

    fun seedHistory(records: List<SeedRecord>) = state.seedHistory(records)

    fun launchMain(assertNoPermissionGate: Boolean = true) {
        val intent =
            checkNotNull(targetContext.packageManager.getLaunchIntentForPackage(packageName)) {
                "no launcher intent for $packageName"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        pollObject(By.pkg(packageName), SHORT_TIMEOUT_MS)
        if (assertNoPermissionGate) {
            assertNull(
                "permission gate is showing; grants did not clear it",
                waitText(PERMISSION_GATE_TITLE, GATE_CHECK_TIMEOUT_MS),
            )
        }
    }

    fun launchIntent(intent: Intent) {
        intent.setPackage(packageName)
        targetContext.startActivity(intent)
        pollObject(By.pkg(packageName), SHORT_TIMEOUT_MS)
    }

    fun awaitTextScreen(): UiObject2 {
        val inputLabel = waitText(ENTER_TEXT, SCREEN_TIMEOUT_MS)
        assertNotNull("translate input screen never appeared", inputLabel)
        assertNotNull(
            "language bar swap button never appeared",
            waitDesc(DESC_SWAP, SHORT_TIMEOUT_MS),
        )
        return inputLabel!!
    }

    fun swapButton(): UiObject2 =
        checkNotNull(waitDesc(DESC_SWAP, SHORT_TIMEOUT_MS)) {
            "Swap languages button not found"
        }

    /** Visible language bar buttons anchored to the vertical band of [DESC_SWAP]. */
    fun languageBarButtons(): Pair<UiObject2, UiObject2> {
        val swap = swapButton()
        val swapBounds = swap.visibleBounds
        val tolerance = maxOf(swapBounds.height(), 60)
        clearA11yCache()
        val rowButtons =
            device
                .findObjects(By.pkg(packageName).clickable(true))
                .orEmpty()
                .filter { node ->
                    val bounds = node.visibleBounds
                    nodeText(node).isNotBlank() && abs(bounds.centerY() - swapBounds.centerY()) <= tolerance
                }.sortedBy { it.visibleBounds.left }
        val source = rowButtons.firstOrNull { it.visibleBounds.centerX() < swapBounds.centerX() }
        val target = rowButtons.firstOrNull { it.visibleBounds.centerX() > swapBounds.centerX() }
        assertNotNull("source language button not found in language bar", source)
        assertNotNull("target language button not found in language bar", target)
        return source!! to target!!
    }

    fun languageBarPair(): Pair<String, String> {
        val (src, tgt) = languageBarButtons()
        return nodeText(src) to nodeText(tgt)
    }

    fun openLanguagePicker(forSource: Boolean) {
        val (src, tgt) = languageBarButtons()
        clickCenter(if (forSource) src else tgt)
        assertNotNull(
            "language picker search bar never appeared",
            pollObject(By.pkg(packageName).clazz(EDIT_TEXT_CLASS), SHORT_TIMEOUT_MS),
        )
    }

    fun typeInPickerSearch(query: String) {
        val searchField =
            checkNotNull(pollObject(By.pkg(packageName).clazz(EDIT_TEXT_CLASS), SHORT_TIMEOUT_MS)) {
                "picker search field not found"
            }
        searchField.click()
        searchField.setText(query)
    }

    fun selectLanguageInPicker(language: Language) {
        typeInPickerSearch(language.englishName)
        val row = waitNodeWithLine(language.nativeName, SHORT_TIMEOUT_MS)
        assertNotNull("language ${language.englishName} (${language.nativeName}) not found in picker", row)
        clickCenter(row!!)
        assertNotNull(
            "did not return from language picker after selecting ${language.englishName}",
            waitDesc(DESC_SWAP, SHORT_TIMEOUT_MS),
        )
    }

    /**
     * Matches either an unmerged Text node or a merged Compose node (such as
     * `ListItem` or `Card`) containing [exactLine] as one of its lines.
     */
    fun waitNodeWithLine(
        exactLine: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): UiObject2? = waitUntil(timeoutMs) { findNodeWithLine(exactLine) }

    fun findNodeWithLine(exactLine: String): UiObject2? {
        clearA11yCache()
        return device
            .findObjects(By.textContains(exactLine))
            .orEmpty()
            .firstOrNull { node ->
                val text = node.text.orEmpty()
                text.lines().any { it.trim() == exactLine }
            }
    }

    fun waitGoneLine(
        exactLine: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): Boolean =
        waitUntil(timeoutMs) {
            if (findNodeWithLine(exactLine) == null) true else null
        } == true

    /** Finds a clickable icon with [desc] aligned vertically with the card containing [rowText]. */
    fun findActionButtonForRow(
        rowText: String,
        desc: String,
    ): UiObject2? {
        val rowNode = findNodeWithLine(rowText) ?: return null
        val rowBounds = rowNode.visibleBounds
        val candidates = device.findObjects(By.pkg(packageName).desc(desc)).orEmpty()
        return candidates.firstOrNull { btn ->
            val cy = btn.visibleBounds.centerY()
            cy in rowBounds.top..rowBounds.bottom
        } ?: candidates.minByOrNull { btn ->
            abs(btn.visibleBounds.centerY() - rowBounds.top)
        }
    }

    fun waitAnyText(
        vararg texts: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ): UiObject2? =
        waitUntil(timeoutMs) {
            texts.firstNotNullOfOrNull { text -> device.findObject(By.text(text)) }
        }

    fun <T : Any> waitUntil(
        timeoutMs: Long,
        condition: () -> T?,
    ): T? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearA11yCache()
            condition()?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearA11yCache()
        return condition()
    }

    fun clickCenter(obj: UiObject2) {
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
    }

    fun assertLanguageBarBecomes(
        expectedSource: String,
        expectedTarget: String,
    ) {
        val matched =
            waitUntil(SHORT_TIMEOUT_MS) {
                val pair = runCatching { languageBarPair() }.getOrNull()
                if (pair == (expectedSource to expectedTarget)) pair else null
            }
        assertTrue(
            "expected language bar $expectedSource -> $expectedTarget, " +
                "got ${runCatching { languageBarPair() }.getOrNull()}",
            matched != null,
        )
    }

    private fun execShellQuiet(
        command: String,
        uiAutomation: android.app.UiAutomation,
    ) {
        try {
            uiAutomation.executeShellCommand(command).close()
        } catch (ignored: SecurityException) {
            // Permission or appop not controllable via shell on this release.
        } catch (ignored: IOException) {
            // Shell pipe error; subsequent UI assertions report any ungranted gate.
        }
    }

    companion object {
        const val SCREEN_TIMEOUT_MS = 20_000L
        const val SHORT_TIMEOUT_MS = 10_000L
        const val TRANSLATE_TIMEOUT_MS = 90_000L
        const val GATE_CHECK_TIMEOUT_MS = 2_000L
        const val POLL_MS = 250L
        const val DEFAULT_TARGET_CODE = "es"

        const val APP_TITLE = "Translate"
        const val ENTER_TEXT = "Enter text"
        const val TRANSLATION_HEADER = "Translation"
        const val TRANSLATION_PLACEHOLDER = "Translation will appear here"
        const val LOADING_TRANSLATOR = "Loading translator\u2026"
        const val TRANSLATOR_LOAD_FAILED = "Couldn\u2019t load translator"
        const val RETRY = "Retry"
        const val COPY = "Copy"
        const val SPEAK = "Speak"
        const val SAVE = "Save"
        const val SAVED = "Saved"
        const val HISTORY = "History"
        const val HISTORY_EMPTY = "No translations yet"
        const val CLEAR_HISTORY = "Clear"
        const val RECENT_LANGUAGES = "Recent languages"
        const val ALL_LANGUAGES = "All languages"
        const val AUTO_DETECT_SUBTITLE = "Auto (detect)"
        const val CAMERA_MODEL_MISSING_BANNER = "Model not installed \u2014 detected text only"
        const val NO_IMAGE_PICKER = "No image picker available"
        const val LISTENING = "Listening\u2026"
        const val TRANSCRIBING = "Transcribing\u2026"
        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val PERMISSION_GRANT = "Grant"
        const val INITIALIZING_SYSTEM = "Initializing System"
        const val DOWNLOADING_REQUIRED_FILES = "Downloading required files."
        const val DOWNLOADING = "Downloading"
        const val DOWNLOAD_FAILED = "Download failed."

        const val DESC_SWAP = "Swap languages"
        const val DESC_HISTORY = "History"
        const val DESC_PHOTOS = "Photos"
        const val DESC_CAMERA = "Camera"
        const val DESC_MIC = "Mic"
        const val DESC_STOP = "Stop"
        const val DESC_CLEAR = "Clear"
        const val DESC_CLOSE = "Close"
        const val DESC_BACK = "Back"
        const val DESC_FAVORITE = "Favorite"
        const val DESC_DELETE = "Delete"
        const val DESC_PAUSE = "Pause"
        const val DESC_PLAY = "Play"
        const val DESC_FLASH_OFF = "Flash off"
        const val DESC_FLASH_ON = "Flash on"

        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val TEXT_VIEW_CLASS = "android.widget.TextView"

        val SPEECH_ERROR_TEXTS =
            listOf(
                "Speech recognition unavailable",
                "Couldn\u2019t start speech recognition",
                "Microphone permission is required",
                "Microphone permission denied",
                "No speech input",
                "No speech recognized",
                "Audio recording error",
                "Client error",
                "Network error",
                "Network timeout",
                "Recognizer busy",
                "Server error",
                "Speech recognition error",
            )

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
