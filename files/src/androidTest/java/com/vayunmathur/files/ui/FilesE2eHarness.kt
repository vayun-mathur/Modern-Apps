package com.vayunmathur.files.ui

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Shared UIAutomator harness for `:files` E2E tests.
 *
 * Uses UiDevice polling rather than compose-test rules because Compose's Espresso
 * idle-sync reflects on hidden InputManager APIs absent on current Android
 * releases. All deadlines use [SystemClock.uptimeMillis] and every fixture name,
 * payload, and file timestamp is deterministic.
 */
internal class FilesE2eHarness {
    val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice = UiDevice.getInstance(instrumentation)
    val targetContext: Context = instrumentation.targetContext
    val packageName: String = targetContext.packageName

    val sandboxDir: File
        get() = File(Environment.getExternalStorageDirectory(), SANDBOX_DIR_NAME)

    /** Executes an ADB shell command and drains stdout so it completes before returning. */
    fun runShell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return try {
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            }
        } catch (_: IOException) {
            ""
        }
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    fun waitFor(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    fun grantAllPermissions() {
        if (permissionsGranted && Environment.isExternalStorageManager()) return
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            if (targetContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                continue
            }
            try {
                runShell("pm grant $packageName $permission")
            } catch (_: SecurityException) {
                // Non-runtime or privileged permission: handled via appops below.
            }
        }
        grantAllFilesAccess()
        for (command in EXTRA_SPECIAL_ACCESS_COMMANDS) {
            try {
                runShell(command.format(packageName))
            } catch (_: SecurityException) {
                // Appop absent on this Android release.
            }
        }
        permissionsGranted = true
    }

    fun grantAllFilesAccess() {
        if (Environment.isExternalStorageManager()) return
        runShell("appops set $packageName MANAGE_EXTERNAL_STORAGE allow")
        waitUntil(
            timeoutMs = GATE_TIMEOUT_MS,
            message = "Environment.isExternalStorageManager() did not become true after appops allow",
        ) {
            Environment.isExternalStorageManager()
        }
    }

    fun resetPrefs(hasPromptedNotifications: Boolean = true) {
        targetContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putBoolean(KEY_HAS_PROMPTED_NOTIFICATIONS, hasPromptedNotifications)
            .commit()
    }

    fun prepareSandbox(): File {
        val dir = sandboxDir
        if (dir.exists()) {
            dir.deleteRecursively()
        }
        assertTrue("failed to create sandbox directory ${dir.absolutePath}", dir.mkdirs())
        dir.setLastModified(FIXED_EPOCH_MS)
        return dir
    }

    fun cleanupSandbox() {
        val dir = sandboxDir
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    fun cleanupAll() {
        grantAllPermissions()
        cleanupSandbox()
        resetPrefs(hasPromptedNotifications = true)
    }

    fun launchApp(expectHome: Boolean = true) {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        if (expectHome) {
            var sawHome = false
            var sawGate = false
            waitUntil(
                timeoutMs = CONTENT_TIMEOUT_MS,
                message = "Home screen never appeared; app may have crashed on launch",
            ) {
                if (device.findObject(By.text(CATEGORIES_HEADER)) != null) {
                    sawHome = true
                    true
                } else if (device.findObject(By.text(GRANT_ALL_FILES_BUTTON)) != null) {
                    sawGate = true
                    true
                } else {
                    false
                }
            }
            assertNull(
                "all-files permission gate is showing; appops grant did not clear it",
                if (sawGate) GRANT_ALL_FILES_BUTTON else device.findObject(By.text(GRANT_ALL_FILES_BUTTON)),
            )
            assertTrue("Home screen never appeared; app may have crashed on launch", sawHome)
        }
    }

    /**
     * Opens Internal storage from Home.
     *
     * HomeScreen renders "Internal storage" twice: first as the non-clickable
     * StorageCard heading, then as the clickable HomeRow below it. Selecting the
     * clickable row (or bottom-most matching node) avoids clicking the card title.
     */
    fun openInternalStorage() {
        val row = findClickableRow(INTERNAL_STORAGE_TITLE)
        assertNotNull("clickable '$INTERNAL_STORAGE_TITLE' row never appeared on Home", row)
        row!!.click()
        assertNotNull(
            "directory listing never appeared after tapping $INTERNAL_STORAGE_TITLE",
            waitFor(By.desc(SEARCH_DESC), CONTENT_TIMEOUT_MS),
        )
    }

    /** Launches Home, opens Internal storage, and enters [SANDBOX_DIR_NAME]. */
    fun openSandbox() {
        launchApp(expectHome = true)
        openInternalStorage()
        enterDirectory(SANDBOX_DIR_NAME)
    }

    fun enterDirectory(name: String) {
        val row = scrollToItem(name)
        assertNotNull("directory '$name' never appeared in listing", row)
        row!!.click()
        waitUntil(
            timeoutMs = CONTENT_TIMEOUT_MS,
            message = "breadcrumb '$name' never appeared after entering directory",
        ) {
            device.findObject(By.text(name)) != null && device.findObject(By.desc(SEARCH_DESC)) != null
        }
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun openDrawer() {
        val menu = waitFor(By.desc(MENU_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("navigation drawer button ('$MENU_DESC') never appeared", menu)
        menu!!.click()
        assertNotNull(
            "navigation drawer did not open",
            waitFor(By.text(HOME_LABEL), CONTENT_TIMEOUT_MS),
        )
    }

    /**
     * Taps an entry inside the open modal navigation drawer, preferring wide
     * `NavigationDrawerItem` rows over compact Home category tiles behind the scrim.
     */
    fun clickDrawerItem(label: String) {
        val pattern = itemPattern(label)
        val minDrawerRowWidth = device.displayWidth / 3
        val deadline = SystemClock.uptimeMillis() + CONTENT_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val candidates =
                device.findObjects(By.clickable(true).text(pattern)).orEmpty() +
                    device.findObjects(By.clickable(true).hasDescendant(By.text(label))).orEmpty()
            val drawerRow = candidates.firstOrNull { it.visibleBounds.width() >= minDrawerRowWidth }
            if (drawerRow != null) {
                drawerRow.click()
                SystemClock.sleep(SETTLE_DELAY_MS)
                return
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        val fallback = findClickableRow(label)
        assertNotNull("drawer item '$label' never appeared", fallback)
        fallback!!.click()
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun openOverflowMenu() {
        val more = waitFor(By.desc(MORE_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("overflow button ('$MORE_DESC') never appeared", more)
        more!!.click()
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun clickMenuItem(label: String) {
        val item = waitFor(By.text(label), CONTENT_TIMEOUT_MS)
        assertNotNull("menu item '$label' never appeared", item)
        item!!.click()
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun openOverflowAndClick(label: String) {
        openOverflowMenu()
        clickMenuItem(label)
    }

    /**
     * Finds a clickable Home/Drawer row matching [title], handling both merged
     * ("Title\nSubtitle" / "Title, Subtitle") and unmerged Compose semantics.
     */
    fun findClickableRow(
        title: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val pattern = itemPattern(title)
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.clickable(true).text(pattern))?.let { return it }
            device.findObject(By.clickable(true).hasDescendant(By.text(title)))?.let { return it }
            val matches = device.findObjects(By.text(pattern)).orEmpty()
            if (matches.size > 1) {
                return matches.maxByOrNull { it.visibleBounds.top }
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        return device.findObjects(By.text(pattern)).orEmpty().maxByOrNull { it.visibleBounds.top }
    }

    /**
     * Matches an exact item name or its merged row/card form ("name\nsize" or "name, subtitle")
     * without falsely matching longer names like "name (1)" or "name.zip".
     */
    fun itemPattern(name: String): Pattern =
        Pattern.compile("^" + Pattern.quote(name) + "(?:[,\\n].*)?$", Pattern.DOTALL)

    fun itemSelector(name: String): BySelector = By.text(itemPattern(name))

    fun waitItem(
        name: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val node = waitFor(itemSelector(name), timeoutMs)
        assertNotNull("item '$name' never appeared in listing", node)
        return node!!
    }

    fun scrollToItem(
        name: String,
        maxSwipes: Int = 6,
    ): UiObject2? {
        waitFor(itemSelector(name), SHORT_WAIT_MS)?.let { return it }
        repeat(maxSwipes) {
            swipeListUp()
            clearAccessibilityCache()
            device.findObject(itemSelector(name))?.let { return it }
        }
        return waitFor(itemSelector(name), SHORT_WAIT_MS)
    }

    fun waitItemGone(
        name: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        waitUntil(timeoutMs = timeoutMs, message = "item '$name' still appears in listing") {
            device.findObject(itemSelector(name)) == null
        }
    }

    fun waitText(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val node = waitFor(By.text(text), timeoutMs)
        assertNotNull("text '$text' never appeared", node)
        return node!!
    }

    fun waitTextContains(
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val node = waitFor(By.textContains(substring), timeoutMs)
        assertNotNull("text containing '$substring' never appeared", node)
        return node!!
    }

    fun waitTextGone(
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        waitUntil(timeoutMs = timeoutMs, message = "text '$text' still appears on screen") {
            device.findObject(By.text(text)) == null
        }
    }

    fun waitDesc(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val node = waitFor(By.desc(desc), timeoutMs)
        assertNotNull("content description '$desc' never appeared", node)
        return node!!
    }

    fun waitDescGone(
        desc: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        waitUntil(timeoutMs = timeoutMs, message = "content description '$desc' still appears") {
            device.findObject(By.desc(desc)) == null
        }
    }

    /** Long-presses [name] to enter selection mode, retrying once if needed. */
    fun longPressItem(name: String) {
        val node = waitFor(By.longClickable(true).text(itemPattern(name)), SHORT_WAIT_MS) ?: waitItem(name)
        node.longClick()
        if (waitFor(By.desc(CLEAR_SELECTION_DESC), SHORT_WAIT_MS) == null) {
            val refreshed = waitItem(name)
            val bounds = refreshed.visibleBounds
            device.swipe(bounds.centerX(), bounds.centerY(), bounds.centerX(), bounds.centerY(), LONG_PRESS_STEPS)
        }
        assertNotNull(
            "selection mode never activated after long-pressing '$name'",
            waitFor(By.desc(CLEAR_SELECTION_DESC), CONTENT_TIMEOUT_MS),
        )
    }

    /**
     * Clicks a dialog confirm button labeled [label], preferring the clickable/bottom-most
     * node so dialogs whose title shares [label] (e.g. RenameDialog) click the button,
     * never the title.
     */
    fun clickDialogConfirm(label: String) {
        val deadline = SystemClock.uptimeMillis() + CONTENT_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val clickable = device.findObject(By.text(label).clickable(true).enabled(true))
            if (clickable != null) {
                clickable.click()
                SystemClock.sleep(SETTLE_DELAY_MS)
                return
            }
            val container = device.findObject(By.clickable(true).enabled(true).hasDescendant(By.text(label)))
            if (container != null) {
                container.click()
                SystemClock.sleep(SETTLE_DELAY_MS)
                return
            }
            val matches = device.findObjects(By.text(label)).orEmpty()
            if (matches.size > 1) {
                matches.maxByOrNull { it.visibleBounds.bottom }?.click()
                SystemClock.sleep(SETTLE_DELAY_MS)
                return
            }
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        val fallback =
            device.findObjects(By.text(label)).orEmpty().maxByOrNull { it.visibleBounds.bottom }
        assertNotNull("dialog button '$label' never appeared", fallback)
        fallback!!.click()
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun setEditText(value: String) {
        val field =
            waitFor(By.clazz(EDIT_TEXT_CLASS), CONTENT_TIMEOUT_MS)
                ?: waitFor(By.focused(true), SHORT_WAIT_MS)
        assertNotNull("text input field never appeared", field)
        field!!.click()
        field.text = value
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun swipeListUp() {
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.78).toInt()
        val endY = (device.displayHeight * 0.25).toInt()
        device.swipe(x, startY, x, endY, SWIPE_STEPS)
        SystemClock.sleep(SETTLE_DELAY_MS)
    }

    fun waitUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        message: String,
        predicate: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (predicate()) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        clearAccessibilityCache()
        assertTrue(message, predicate())
    }

    fun writeDeterministicFile(
        parent: File,
        name: String,
        content: String,
        modifiedMs: Long = FIXED_EPOCH_MS,
    ): File {
        val file = File(parent, name)
        file.parentFile?.mkdirs()
        file.writeText(content)
        file.setLastModified(modifiedMs)
        return file
    }

    fun createDeterministicPng(
        file: File,
        modifiedMs: Long = FIXED_EPOCH_MS,
    ): File {
        file.parentFile?.mkdirs()
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(42, 130, 210))
        file.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap.recycle()
        file.setLastModified(modifiedMs)
        return file
    }

    fun createDeterministicZip(
        zipFile: File,
        entries: Map<String, String>,
        modifiedMs: Long = FIXED_EPOCH_MS,
    ): File {
        zipFile.parentFile?.mkdirs()
        ZipOutputStream(zipFile.outputStream()).use { out ->
            for ((entryName, payload) in entries) {
                val entry = ZipEntry(entryName).apply { time = modifiedMs }
                out.putNextEntry(entry)
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.closeEntry()
            }
        }
        zipFile.setLastModified(modifiedMs)
        return zipFile
    }

    companion object {
        @Volatile
        private var permissionsGranted = false

        const val CONTENT_TIMEOUT_MS = 15_000L
        const val GATE_TIMEOUT_MS = 4_000L
        const val SHORT_WAIT_MS = 3_000L
        const val POLL_INTERVAL_MS = 150L
        const val SETTLE_DELAY_MS = 200L
        const val SWIPE_STEPS = 18
        const val LONG_PRESS_STEPS = 120

        const val FIXED_EPOCH_MS = 1_735_689_600_000L
        const val SANDBOX_DIR_NAME = "00_E2eFiles"

        const val PREFS_NAME = "files_prefs"
        const val KEY_HAS_PROMPTED_NOTIFICATIONS = "has_prompted_notifications"

        const val APP_NAME = "Files"
        const val HOME_LABEL = "Home"
        const val INTERNAL_STORAGE_TITLE = "Internal storage"
        const val CATEGORIES_HEADER = "Categories"
        const val BOOKMARKS_HEADER = "Bookmarks"
        const val TRASH_LABEL = "Trash"
        const val TRASH_AUTO_DELETE_NOTE = "Deleted after 30 days"
        const val TRASH_EMPTY_STATE = "Trash is empty"

        const val PERMISSION_PURPOSE_ALL_FILES = "All device files"
        const val GRANT_ALL_FILES_BUTTON = "Grant All Files Access"
        const val ENABLE_NOTIFICATIONS_TITLE = "Enable Notifications?"
        const val NOTIFICATION_RATIONALE = "Show progress for zipping and unzipping files."
        const val ENABLE_BUTTON = "Enable"
        const val SKIP_BUTTON = "Skip"

        const val MENU_DESC = "Menu"
        const val MORE_DESC = "More"
        const val SEARCH_DESC = "Search"
        const val CLOSE_SEARCH_DESC = "Close search"
        const val CLEAR_SELECTION_DESC = "Clear selection"
        const val CLEAR_CLIPBOARD_DESC = "Clear clipboard"
        const val DELETE_DESC = "Delete"
        const val CLOSE_DESC = "Close"
        const val EDIT_DESC = "Edit"
        const val SAVE_DESC = "Save"
        const val DONE_EDITING_DESC = "Done editing"

        const val EMPTY_FOLDER_STATE = "Nothing here"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"

        const val NEW_FOLDER_ITEM = "New folder"
        const val NEW_FILE_ITEM = "New file"
        const val CREATE_BUTTON = "Create"
        const val CANCEL_BUTTON = "Cancel"
        const val CLOSE_BUTTON = "Close"
        const val RENAME_ITEM = "Rename"
        const val PROPERTIES_ITEM = "Properties"
        const val COPY_ITEM = "Copy"
        const val CUT_ITEM = "Cut"
        const val PASTE_BUTTON = "Paste"
        const val SELECT_ALL_ITEM = "Select all"
        const val ADD_BOOKMARK_ITEM = "Add bookmark"
        const val ARCHIVE_ITEM = "Archive"
        const val ARCHIVE_DIALOG_TITLE = "Archive Selection"
        const val EXTRACT_ITEM = "Extract"
        const val OPTIMIZE_SPACE_ITEM = "Optimize space"
        const val OPTIMIZE_BUTTON = "Optimize"
        const val DELETE_BUTTON = "Delete"
        const val DELETE_PERMANENTLY_MESSAGE = "This cannot be undone."
        const val ZIP_BROWSE_ONLY_MSG = "Extract zip to open files"

        const val SORT_NAME = "Name"
        const val SORT_DATE = "Date"
        const val SORT_SIZE = "Size"
        const val SORT_TYPE = "Type"
        const val SORT_ASCENDING = "Ascending"
        const val SORT_DESCENDING = "Descending"
        const val GRID_VIEW_ITEM = "Grid view"
        const val LIST_VIEW_ITEM = "List view"
        const val SHOW_HIDDEN_ITEM = "Show hidden files"
        const val HIDE_HIDDEN_ITEM = "Hide hidden files"

        private val EXTRA_SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
