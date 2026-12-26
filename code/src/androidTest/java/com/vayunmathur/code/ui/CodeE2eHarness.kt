package com.vayunmathur.code.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.code.data.EditorPrefs
import com.vayunmathur.code.data.GitRepo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import kotlin.math.abs

/**
 * Shared UiAutomator, DataStore, and deterministic workspace harness for `:code` E2E tests.
 *
 * Uses UiDevice polling rather than compose-test rules because Espresso idle-sync reflects on
 * removed hidden InputManager APIs on current Android releases. All deadlines use monotonic
 * [SystemClock.uptimeMillis] and all workspace paths/fixtures are deterministic.
 */
internal class CodeE2eHarness {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val targetContext: Context = instrumentation.targetContext
    val packageName: String = targetContext.packageName
    val workspaceDir: File = File(Environment.getExternalStorageDirectory(), WORKSPACE_NAME)

    fun grantAllPermissions() {
        val ua: UiAutomation = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            execShellQuiet(ua, "pm grant $packageName $permission")
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            execShellQuiet(ua, command.format(packageName))
        }
    }

    /** Clears all persisted editor preferences/session state and removes the test workspace. */
    fun resetState() {
        grantAllPermissions()
        runBlocking {
            val prefs = EditorPrefs(targetContext)
            prefs.clearFolderPath()
            prefs.setSession(emptyList(), null)
            prefs.setRecentFiles(emptyList())
            prefs.setUserSnippets(emptyList())
            prefs.setFoldState(emptyMap())
            prefs.resetAll()
            prefs.setGitUsername("")
            prefs.setGitToken("")
            prefs.setGitAuthorName("")
            prefs.setGitAuthorEmail("")
        }
        if (workspaceDir.exists()) {
            workspaceDir.deleteRecursively()
        }
    }

    /** Removes the deterministic workspace and resets preferences after a test finishes. */
    fun cleanup() {
        resetState()
    }

    /**
     * Populates [workspaceDir] with deterministic files (relative path -> UTF-8 content) and
     * optionally pre-seeds the saved folder and open-tab session in [EditorPrefs].
     */
    fun seedWorkspace(
        files: Map<String, String>,
        dirs: List<String> = emptyList(),
        openFolderInPrefs: Boolean = false,
        sessionRelativePaths: List<String> = emptyList(),
        activeRelativePath: String? = sessionRelativePaths.firstOrNull(),
    ): File {
        if (workspaceDir.exists()) workspaceDir.deleteRecursively()
        assertTrue("failed to create workspace dir $workspaceDir", workspaceDir.mkdirs())
        for (dir in dirs) {
            val target = File(workspaceDir, dir)
            assertTrue("failed to create dir $target", target.mkdirs() || target.isDirectory)
        }
        for ((relPath, content) in files) {
            val target = File(workspaceDir, relPath)
            target.parentFile?.mkdirs()
            target.writeText(content, Charsets.UTF_8)
        }
        if (openFolderInPrefs || sessionRelativePaths.isNotEmpty()) {
            runBlocking {
                val prefs = EditorPrefs(targetContext)
                if (openFolderInPrefs) {
                    prefs.setFolderPath(workspaceDir.absolutePath)
                }
                if (sessionRelativePaths.isNotEmpty()) {
                    val absPaths = sessionRelativePaths.map { File(workspaceDir, it).absolutePath }
                    val current = activeRelativePath?.let { File(workspaceDir, it).absolutePath }
                    prefs.setSession(absPaths, current)
                }
            }
        }
        return workspaceDir
    }

    /** Creates an offline deterministic git repository inside [workspaceDir] with an initial commit. */
    fun seedGitRepo(
        committedFiles: Map<String, String>,
        workingTreeFiles: Map<String, String> = emptyMap(),
        openFolderInPrefs: Boolean = true,
        sessionRelativePaths: List<String> = emptyList(),
    ): File {
        seedWorkspace(
            files = committedFiles,
            openFolderInPrefs = openFolderInPrefs,
            sessionRelativePaths = sessionRelativePaths,
        )
        GitRepo.init(workspaceDir)
        for (relPath in committedFiles.keys) {
            GitRepo.stage(workspaceDir, relPath)
        }
        GitRepo.commit(workspaceDir, INITIAL_COMMIT_MESSAGE, GIT_AUTHOR_NAME, GIT_AUTHOR_EMAIL)
        for ((relPath, content) in workingTreeFiles) {
            val target = File(workspaceDir, relPath)
            target.parentFile?.mkdirs()
            target.writeText(content, Charsets.UTF_8)
        }
        return workspaceDir
    }

    /** Launches [MainActivity], asserts the permission gate stays clear, and waits past loading. */
    fun launch(expectedReadyText: String? = null) {
        grantAllPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        awaitPastPermissionGateAndLoading(expectedReadyText)
    }

    /** Launches [MainActivity] with an `ACTION_VIEW` file intent for an external file. */
    fun launchViewIntent(
        file: File,
        mimeType: String = "text/plain",
        expectedReadyText: String = file.name,
    ) {
        grantAllPermissions()
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setClassName(packageName, MAIN_ACTIVITY_CLASS)
                setDataAndType(Uri.fromFile(file), mimeType)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        awaitPastPermissionGateAndLoading(expectedReadyText)
    }

    /** Launches [MainActivity] directly into Settings via `ACTION_APPLICATION_PREFERENCES`. */
    fun launchSettingsViaAppInfo() {
        grantAllPermissions()
        val intent =
            Intent(Intent.ACTION_APPLICATION_PREFERENCES).apply {
                setClassName(packageName, MAIN_ACTIVITY_CLASS)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        awaitPastPermissionGateAndLoading("Settings")
    }

    private fun awaitPastPermissionGateAndLoading(expectedReadyText: String?) {
        assertTrue(
            "app window never appeared for $packageName",
            device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS),
        )
        if (expectedReadyText != null) {
            waitText(expectedReadyText, CONTENT_TIMEOUT_MS)
        } else {
            waitCondition("Route.Loading never resolved to Route.Editor", CONTENT_TIMEOUT_MS) {
                device.hasObject(By.text("No file open")) ||
                    device.hasObject(By.desc("Undo")) ||
                    device.hasObject(By.text(PERMISSION_GATE_TITLE))
            }
        }
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    fun clearAccessibilityCache() {
        runCatching { instrumentation.uiAutomation.clearCache() }
    }

    fun waitForObject(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearAccessibilityCache()
            val found =
                try {
                    device.findObject(selector)
                } catch (_: StaleObjectException) {
                    null
                }
            if (found != null) return found
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.text(text), timeoutMs)
        assertNotNull("expected text '$text'", obj)
        return obj!!
    }

    fun waitTextContains(
        part: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.textContains(part), timeoutMs)
        assertNotNull("expected text containing '$part'", obj)
        return obj!!
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(By.pkg(packageName).desc(desc), timeoutMs)
        assertNotNull("expected contentDescription '$desc'", obj)
        return obj!!
    }

    fun findButtonByDesc(desc: String): UiObject2? =
        try {
            clearAccessibilityCache()
            val containers =
                device.findObjects(By.pkg(packageName).clickable(true).hasDescendant(By.desc(desc))).orEmpty()
            containers.minByOrNull { node ->
                val b = node.visibleBounds
                b.width().toLong() * b.height().toLong()
            } ?: device.findObject(By.pkg(packageName).desc(desc).clickable(true))
                ?: device.findObject(By.pkg(packageName).desc(desc))?.let { it.parent ?: it }
        } catch (_: StaleObjectException) {
            null
        }

    fun waitButtonByDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            findButtonByDesc(desc)?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        val inner = waitDesc(desc, SHORT_TIMEOUT_MS)
        return inner.parent ?: inner
    }

    fun waitGoneText(
        text: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        waitCondition("expected text '$text' to disappear", timeoutMs) {
            !device.hasObject(By.text(text))
        }
    }

    fun waitGoneDesc(
        desc: String,
        timeoutMs: Long = SHORT_TIMEOUT_MS,
    ) {
        waitCondition("expected contentDescription '$desc' to disappear", timeoutMs) {
            !device.hasObject(By.pkg(packageName).desc(desc))
        }
    }

    fun hasText(text: String): Boolean {
        clearAccessibilityCache()
        return device.hasObject(By.text(text))
    }

    fun hasDesc(desc: String): Boolean {
        clearAccessibilityCache()
        return device.hasObject(By.pkg(packageName).desc(desc))
    }

    fun clickText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        repeat(3) { attempt ->
            try {
                waitText(text, timeoutMs).click()
                device.waitForIdle()
                return
            } catch (e: StaleObjectException) {
                if (attempt == 2) throw e
                SystemClock.sleep(POLL_INTERVAL_MS)
            }
        }
    }

    /**
     * Clicks a non-EditText control with exact [text], preferring a clickable node (so buttons
     * like "Rename", "Commit", "Replace", or "Reset" are picked over dialog titles/headings).
     */
    fun clickActionText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        repeat(3) { attempt ->
            try {
                var target: UiObject2? = null
                waitCondition("clickable action '$text' never appeared", timeoutMs) {
                    val candidates =
                        device.findObjects(By.text(text)).filter { it.className != EDIT_TEXT_CLASS }
                    target = candidates.lastOrNull { it.isClickable } ?: candidates.lastOrNull()
                    target != null
                }
                target!!.click()
                device.waitForIdle()
                return
            } catch (e: StaleObjectException) {
                if (attempt == 2) throw e
                SystemClock.sleep(POLL_INTERVAL_MS)
            }
        }
    }

    fun clickDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        repeat(3) { attempt ->
            try {
                waitButtonByDesc(desc, timeoutMs).click()
                device.waitForIdle()
                return
            } catch (e: StaleObjectException) {
                if (attempt == 2) throw e
                SystemClock.sleep(POLL_INTERVAL_MS)
            }
        }
    }

    fun dismissImeIfShown() {
        val shown =
            runCatching {
                device.executeShellCommand("dumpsys input_method").contains("mInputShown=true")
            }.getOrDefault(false)
        if (shown) {
            device.pressBack()
            device.waitForIdle()
            SystemClock.sleep(200L)
        }
    }

    fun openDrawer() {
        clickDesc("Menu")
        waitCondition("navigation drawer never opened", SHORT_TIMEOUT_MS) {
            device.hasObject(By.desc("Open folder")) || device.hasObject(By.text("Explorer"))
        }
    }

    /** Closes the phone navigation drawer by tapping the scrim on the far right edge. */
    fun closeDrawer() {
        device.click(device.displayWidth - 8, device.displayHeight / 2)
        device.waitForIdle()
        waitCondition("navigation drawer never closed", SHORT_TIMEOUT_MS) {
            !device.hasObject(By.desc("New file")) && !device.hasObject(By.text("No folder opened"))
        }
    }

    /** Opens the per-row overflow menu (`More`) for tree item [name] inside the open drawer. */
    fun openTreeRowMenu(name: String) {
        val rowText = waitText(name)
        val direct = rowText.findObject(By.desc("More")) ?: rowText.parent?.findObject(By.desc("More"))
        if (direct != null) {
            direct.click()
            device.waitForIdle()
            return
        }
        val rowBounds = rowText.visibleBounds
        val maxDeltaY = maxOf(rowBounds.height(), 60)
        val matched =
            device
                .findObjects(By.desc("More"))
                .filter { abs(it.visibleBounds.centerY() - rowBounds.centerY()) <= maxDeltaY }
                .minByOrNull { abs(it.visibleBounds.centerY() - rowBounds.centerY()) }
        assertNotNull("could not locate More menu button for tree row '$name'", matched)
        matched!!.click()
        device.waitForIdle()
    }

    /** Opens the `EditorToolbar` overflow menu (`More`) when the drawer is closed. */
    fun openToolbarMenu() {
        clickDesc("More")
        waitText("Command palette", SHORT_TIMEOUT_MS)
    }

    /**
     * Runs a command through `EditorToolbar` -> `Command palette`, filtering by [commandLabel].
     * Reliable across compact phone heights because `Command palette` is always item #1.
     */
    fun runCommandPalette(commandLabel: String) {
        openToolbarMenu()
        clickActionText("Command palette")
        waitText("Close")
        setEditText(0, commandLabel)
        clickActionText(commandLabel)
    }

    fun editTexts(timeoutMs: Long = CONTENT_TIMEOUT_MS): List<UiObject2> {
        var found: List<UiObject2> = emptyList()
        waitCondition("no EditText appeared", timeoutMs) {
            found = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
            found.isNotEmpty()
        }
        return found
    }

    fun setEditText(
        index: Int,
        value: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        var field: UiObject2? = null
        waitCondition("EditText index $index never appeared", timeoutMs) {
            val fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS))
            field = fields.getOrNull(index)
            field != null
        }
        field!!.click()
        field!!.text = value
        device.waitForIdle()
    }

    /**
     * Returns the classic `CodeEditor` `BasicTextField`. Because `CodeEditor` attaches
     * `verticalScroll` directly to `BasicTextField`, Compose exposes it as a clickable,
     * focusable `ScrollView` rather than an `EditText` (distinct from the non-clickable
     * line-number gutter `ScrollView` and from FindBar's `OutlinedTextField` `EditText`s).
     */
    fun editorField(timeoutMs: Long = CONTENT_TIMEOUT_MS): UiObject2 {
        var target: UiObject2? = null
        waitCondition("no CodeEditor field appeared", timeoutMs) {
            target =
                device
                    .findObjects(
                        By
                            .pkg(packageName)
                            .clazz(SCROLL_VIEW_CLASS)
                            .clickable(true)
                            .focusable(true),
                    ).orEmpty()
                    .lastOrNull()
                    ?: device.findObjects(By.clazz(EDIT_TEXT_CLASS)).orEmpty().lastOrNull()
            target != null
        }
        return target!!
    }

    /** Returns the current text reported by the active `CodeEditor` field. */
    fun editorText(timeoutMs: Long = CONTENT_TIMEOUT_MS): String = editorField(timeoutMs).text.orEmpty()

    fun scrollDown() {
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78).toInt()
        val endY = (device.displayHeight * 0.25).toInt()
        device.swipe(cx, startY, cx, endY, 32)
        device.waitForIdle()
        SystemClock.sleep(200L)
    }

    fun scrollUp() {
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 0.25).toInt()
        val endY = (device.displayHeight * 0.78).toInt()
        device.swipe(cx, startY, cx, endY, 32)
        device.waitForIdle()
        SystemClock.sleep(200L)
    }

    fun scrollToText(
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        val safeBottomY = (device.displayHeight * 0.85).toInt()
        repeat(maxSwipes) {
            clearAccessibilityCache()
            val obj = device.findObject(By.text(text))
            if (obj != null) {
                if (obj.visibleBounds.centerY() <= safeBottomY) return obj
                scrollDown()
                clearAccessibilityCache()
                return device.findObject(By.text(text)) ?: obj
            }
            scrollDown()
        }
        return waitText(text, SHORT_TIMEOUT_MS)
    }

    fun scrollUpToText(
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        repeat(maxSwipes) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            scrollUp()
        }
        return waitText(text, SHORT_TIMEOUT_MS)
    }

    fun scrollToDesc(
        desc: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        repeat(maxSwipes) {
            clearAccessibilityCache()
            device.findObject(By.pkg(packageName).desc(desc))?.let { return it }
            scrollDown()
        }
        return waitDesc(desc, SHORT_TIMEOUT_MS)
    }

    /** Finds the checkable node representing a `SettingsSwitchRow` with headline [title]. */
    fun findSwitchRow(title: String): UiObject2 {
        scrollToText(title)
        clearAccessibilityCache()
        device.findObject(By.checkable(true).hasDescendant(By.text(title)))?.let { return it }
        device.findObject(By.checkable(true).textContains(title))?.let { return it }
        var cur: UiObject2? = waitText(title)
        while (cur != null) {
            if (cur.isCheckable) return cur
            cur = cur.parent
        }
        throw AssertionError("could not find checkable SettingsSwitchRow for '$title'")
    }

    fun waitCondition(
        failureMessage: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val ok =
                try {
                    condition()
                } catch (_: StaleObjectException) {
                    false
                }
            if (ok) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        assertTrue(failureMessage, condition())
    }

    private fun execShellQuiet(
        uiAutomation: UiAutomation,
        command: String,
    ) {
        try {
            uiAutomation.executeShellCommand(command).close()
        } catch (_: SecurityException) {
            // Unavailable on this release; subsequent UI assertions report any missing grant.
        } catch (_: IOException) {
            // Shell pipe error; subsequent UI assertions report any missing grant.
        }
    }

    companion object {
        const val WORKSPACE_NAME = "00_code_e2e"
        const val CONTENT_TIMEOUT_MS = 15_000L
        const val SHORT_TIMEOUT_MS = 5_000L
        const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        const val INITIAL_COMMIT_MESSAGE = "Initial commit"
        const val GIT_AUTHOR_NAME = "Code Tester"
        const val GIT_AUTHOR_EMAIL = "tester@example.com"
        private const val POLL_INTERVAL_MS = 150L
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
        private const val SCROLL_VIEW_CLASS = "android.widget.ScrollView"
        private const val MAIN_ACTIVITY_CLASS = "com.vayunmathur.code.MainActivity"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set --uid %s MANAGE_EXTERNAL_STORAGE allow",
                "appops set %s MANAGE_EXTERNAL_STORAGE allow",
            )
    }
}
