package com.vayunmathur.todo.ui

import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.HabitLog
import com.vayunmathur.todo.data.SyncSnapshot
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.data.TodoSettings
import com.vayunmathur.todo.data.upsertList
import com.vayunmathur.todo.platform.IntentRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Shared deterministic harness for `:todo` on-device E2E tests.
 *
 * Uses `SystemClock.uptimeMillis()` exclusively for wait deadlines and fixed epoch
 * constants for seeded fixtures so every run is offline-reliable and deterministic
 * on a headless `Medium_Phone` emulator.
 */
internal object TodoE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 5_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val POLL_MS = 100L
    const val SAVE_SETTLE_MS = 600L
    const val DIALOG_PARENT_DEPTH = 10

    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    const val SEARCH_TODAY = "Search Today"
    const val SEARCH_INBOX = "Search Inbox"
    const val SEARCH_UPCOMING = "Search Upcoming"
    const val SEARCH_HABITS = "Search Habits"
    const val SEARCH_GROCERIES = "Search Groceries"
    const val SEARCH_PRIORITY = "Search Priority"
    const val SEARCH_ALL = "Search All tasks"
    const val SEARCH_COMPLETED = "Search Completed"

    // Fixed deterministic timestamps (never wall-clock relative).
    // 2020-01-01T00:00:00Z — guaranteed overdue, so Today view always displays it under Overdue.
    const val FIXED_PAST_DUE_MS = 1_577_836_800_000L

    // 2025-01-01T00:00:00Z — deterministic creation/completion baseline.
    const val FIXED_CREATED_AT_MS = 1_735_689_600_000L

    // 2099-06-15T00:00:00Z — guaranteed upcoming (Later bucket).
    const val FIXED_FUTURE_DUE_EARLY_MS = 4_085_164_800_000L

    // 2100-01-01T00:00:00Z — guaranteed after FIXED_FUTURE_DUE_EARLY_MS (also useful for future startAt).
    const val FIXED_FUTURE_DUE_LATE_MS = 4_102_444_800_000L

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    val context: Context get() = instrumentation.targetContext
    val packageName: String get() = context.packageName
    val repo: TodoRepository get() = TodoRepository.get(context)
    val settings: TodoSettings get() = TodoSettings(context)

    /** Runs a suspend block off the instrumentation thread without coroutines-test clashes. */
    fun <T> sync(block: suspend () -> T): T {
        var result: T? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                result = block()
            } catch (e: Throwable) {
                failure = e
            } finally {
                latch.countDown()
            }
        }
        assertTrue("sync coroutine timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    /** Clears all Room tables, notifications, pending intents, and resets preferences to clean defaults. */
    fun resetAppState() {
        IntentRouter.consume()
        context.getSystemService(NotificationManager::class.java)?.cancelAll()
        sync {
            repo.inTransaction {
                repo.dao.deleteAll()
                repo.listDao.deleteAll()
                repo.habitLogDao.deleteAll()
                repo.snapshotDao.deleteByKind(SyncSnapshot.KIND_LIST)
                repo.snapshotDao.deleteAllExcept(SyncSnapshot.KIND_LIST)
            }
            settings.resetAll()
        }
    }

    fun seedLists(vararg lists: TodoList) {
        sync {
            for (list in lists) {
                repo.upsertList(list)
            }
        }
    }

    fun seedTodos(vararg todos: Todo) {
        sync {
            for (todo in todos) {
                repo.upsert(todo)
            }
        }
    }

    fun seedHabitLogs(vararg logs: HabitLog) {
        sync {
            for (log in logs) {
                repo.habitLogDao.insert(log)
            }
        }
    }

    @Volatile
    private var permissionsGranted = false

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    fun waitFor(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        dev: UiDevice = device,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            dev.findObject(selector)?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return dev.findObject(selector)
    }

    /** Finds the top-bar ScaffoldSearch EditText (distinct from the body QuickAddBar EditText). */
    fun findSearchField(dev: UiDevice = device): UiObject2 {
        var found: UiObject2? = null
        pollUntil(CONTENT_TIMEOUT_MS) {
            val fields = dev.findObjects(By.pkg(packageName).clazz(EDIT_TEXT_CLASS)).orEmpty()
            found = fields.minByOrNull { it.visibleBounds.top }
            found != null
        }
        assertNotNull("search field never appeared", found)
        return found!!
    }

    /** Finds the inline QuickAddBar EditText below the top bar. */
    fun findQuickAddField(dev: UiDevice = device): UiObject2 {
        var found: UiObject2? = null
        pollUntil(CONTENT_TIMEOUT_MS) {
            val fields = dev.findObjects(By.pkg(packageName).clazz(EDIT_TEXT_CLASS)).orEmpty()
            found = fields
                .filter { it.visibleBounds.top >= dev.displayHeight / 10 }
                .minByOrNull { it.visibleBounds.top }
                ?: fields.maxByOrNull { it.visibleBounds.top }
            found != null
        }
        assertNotNull("quick-add field never appeared", found)
        return found!!
    }

    /** Finds an EditText scoped strictly inside the dialog containing [dialogTitle]. */
    fun findDialogEditText(
        dialogTitle: String,
        index: Int = 0,
        dev: UiDevice = device,
    ): UiObject2 {
        val title = waitFor(By.text(dialogTitle), CONTENT_TIMEOUT_MS, dev)
        assertNotNull("dialog '$dialogTitle' never appeared", title)
        var node = title!!.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: return@repeat
            val edits =
                current
                    .findObjects(By.clazz(EDIT_TEXT_CLASS))
                    .orEmpty()
                    .sortedBy { it.visibleBounds.top }
            if (edits.size > index) {
                return edits[index]
            }
            node = current.parent
        }
        throw AssertionError("EditText #$index not inside '$dialogTitle' dialog")
    }

    fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation = instrumentation.uiAutomation,
        packageManager: PackageManager = context.packageManager,
        pkg: String = packageName,
    ) {
        if (permissionsGranted && pkg == packageName) return
        val info =
            try {
                packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            if (pkg == packageName && context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                continue
            }
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission.
            } catch (ignored: IOException) {
                // Shell pipe failed; downstream assertions report missing permissions.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release.
            } catch (ignored: IOException) {
                // Shell pipe failed.
            }
        }
        if (pkg == packageName) permissionsGranted = true
    }

    /** Launches the app into its default view and asserts the list chrome is ready. */
    fun launch(expectedSearchPlaceholder: String = SEARCH_TODAY): UiDevice {
        grantAllRequestedPermissions()
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        var sawList = false
        var sawGate = false
        pollUntil(CONTENT_TIMEOUT_MS) {
            if (device.findObject(By.text(expectedSearchPlaceholder)) != null &&
                device.findObject(By.text("Add a task")) != null
            ) {
                sawList = true
                true
            } else if (device.findObject(By.text(PERMISSION_GATE_TITLE)) != null) {
                sawGate = true
                true
            } else {
                false
            }
        }
        assertNull(
            "permission gate is showing; grants did not clear it",
            if (sawGate) PERMISSION_GATE_TITLE else device.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        assertTrue(
            "todo list never appeared ($expectedSearchPlaceholder)",
            sawList,
        )
        assertEquals(packageName, device.currentPackageName)
        return device
    }

    /** Monotonic uptime-based polling helper (never uses wall clock). */
    fun pollUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        clearAccessibilityCache()
        return condition()
    }

    /** Opens the navigation drawer via the Menu button, retrying once if tapped mid-transition. */
    fun openDrawer(dev: UiDevice = device) {
        val menu = waitFor(By.pkg(packageName).desc("Menu"), CONTENT_TIMEOUT_MS, dev)
        assertNotNull("Menu button not found", menu)
        menu!!.click()
        if (waitFor(By.text("Inbox"), 2_500L, dev) != null) return
        val retryMenu = waitFor(By.pkg(packageName).desc("Menu"), SHORT_TIMEOUT_MS, dev)
        retryMenu?.click()
        assertNotNull(
            "navigation drawer did not open",
            waitFor(By.text("Inbox"), CONTENT_TIMEOUT_MS, dev),
        )
    }

    /** Opens the drawer, scrolls if needed, selects [label], and waits for its list view. */
    fun openDrawerView(
        label: String,
        expectedSearchPlaceholder: String = "Search $label",
        dev: UiDevice = device,
    ) {
        openDrawer(dev)
        val item = scrollDrawerUntilFound(By.text(label), dev)
        assertNotNull("drawer item '$label' not found", item)
        item!!.click()
        assertNotNull(
            "view '$label' never appeared ($expectedSearchPlaceholder)",
            dev.wait(Until.findObject(By.text(expectedSearchPlaceholder)), CONTENT_TIMEOUT_MS),
        )
    }

    /** Opens Settings from the navigation drawer. */
    fun openSettings(dev: UiDevice = device) {
        openDrawer(dev)
        val item = scrollDrawerUntilFound(By.text("Settings"), dev)
        assertNotNull("Settings drawer item not found", item)
        item!!.click()
        assertNotNull(
            "Settings screen never appeared",
            dev.wait(Until.findObject(By.text("Show completed tasks")), CONTENT_TIMEOUT_MS),
        )
    }

    /** Scrolls the drawer vertically until [selector] is visible. */
    fun scrollDrawerUntilFound(
        selector: BySelector,
        dev: UiDevice = device,
        maxSwipes: Int = 10,
    ): UiObject2? {
        clearAccessibilityCache()
        dev.findObject(selector)?.let { return it }
        val x = (dev.displayWidth / 4).coerceAtLeast(100)
        val startY = dev.displayHeight * 3 / 4
        val endY = dev.displayHeight / 4
        repeat(maxSwipes) {
            dev.swipe(x, startY, x, endY, 18)
            SystemClock.sleep(300L)
            waitFor(selector, 500L, dev)?.let { return it }
        }
        clearAccessibilityCache()
        return dev.findObject(selector)
    }

    /** Scrolls the main vertical screen content down until [selector] is visible. */
    fun scrollDownUntilFound(
        selector: BySelector,
        dev: UiDevice = device,
        maxSwipes: Int = 10,
    ): UiObject2? {
        clearAccessibilityCache()
        dev.findObject(selector)?.let { return it }
        val x = dev.displayWidth / 2
        val startY = dev.displayHeight * 3 / 4
        val endY = dev.displayHeight / 4
        repeat(maxSwipes) {
            dev.swipe(x, startY, x, endY, 18)
            SystemClock.sleep(300L)
            waitFor(selector, 500L, dev)?.let { return it }
        }
        clearAccessibilityCache()
        return dev.findObject(selector)
    }

    /** Scrolls inside a centered AlertDialog's scrollable content until [selector] is visible. */
    fun scrollDialogUntilFound(
        selector: BySelector,
        dev: UiDevice = device,
        maxSwipes: Int = 8,
    ): UiObject2? {
        clearAccessibilityCache()
        dev.findObject(selector)?.let { return it }
        val x = dev.displayWidth / 2
        val startY = dev.displayHeight * 3 / 5
        val endY = dev.displayHeight * 2 / 5
        repeat(maxSwipes) {
            dev.swipe(x, startY, x, endY, 18)
            SystemClock.sleep(300L)
            waitFor(selector, 500L, dev)?.let { return it }
        }
        clearAccessibilityCache()
        return dev.findObject(selector)
    }

    /** Scrolls the main vertical screen content up until [selector] is visible. */
    fun scrollUpUntilFound(
        selector: BySelector,
        dev: UiDevice = device,
        maxSwipes: Int = 10,
    ): UiObject2? {
        clearAccessibilityCache()
        dev.findObject(selector)?.let { return it }
        val x = dev.displayWidth / 2
        val startY = dev.displayHeight / 4
        val endY = dev.displayHeight * 3 / 4
        repeat(maxSwipes) {
            dev.swipe(x, startY, x, endY, 18)
            SystemClock.sleep(300L)
            waitFor(selector, 500L, dev)?.let { return it }
        }
        clearAccessibilityCache()
        return dev.findObject(selector)
    }

    /** Navigates back from a DetailScaffold screen via its Back button and verifies the list reappears. */
    fun navigateBackToList(
        expectedSearchPlaceholder: String? = null,
        dev: UiDevice = device,
    ) {
        clearAccessibilityCache()
        val backButton = dev.findObject(By.pkg(packageName).desc("Back"))
        if (backButton != null) {
            backButton.click()
        } else {
            dev.pressBack()
        }
        val selector =
            if (expectedSearchPlaceholder != null) {
                By.text(expectedSearchPlaceholder)
            } else {
                By.textStartsWith("Search ")
            }
        if (waitFor(selector, SHORT_TIMEOUT_MS, dev) == null) {
            // If IME swallowed a hardware back or focus was held, press back once more.
            dev.pressBack()
            assertNotNull(
                "did not return to todo list",
                waitFor(selector, CONTENT_TIMEOUT_MS, dev),
            )
        }
    }

    /** Creates a task via FAB, sets title (and optional notes), and returns cleanly to the list. */
    fun createTodoViaFab(
        title: String,
        notes: String? = null,
        expectedSearchPlaceholder: String = SEARCH_TODAY,
        dev: UiDevice = device,
    ) {
        val fab = dev.wait(Until.findObject(By.desc("Add")), CONTENT_TIMEOUT_MS)
        assertNotNull("create-todo FAB never appeared", fab)
        fab!!.click()
        assertNotNull(
            "todo editor never opened",
            dev.wait(Until.findObject(By.text("Notes")), CONTENT_TIMEOUT_MS),
        )
        val fields = dev.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("editor fields never appeared", fields)
        fields!![0].click()
        fields[0].setText(title)
        if (notes != null && fields.size > 1) {
            fields[1].click()
            fields[1].setText(notes)
        }
        SystemClock.sleep(SAVE_SETTLE_MS)
        navigateBackToList(expectedSearchPlaceholder, dev)
        assertTrue(
            "created todo '$title' is not listed",
            pollUntil(CONTENT_TIMEOUT_MS) { dev.findObject(By.text(title)) != null },
        )
    }

    /** Clicks [buttonText] inside the AlertDialog/DatePickerDialog containing [dialogTitle]. */
    fun clickDialogButton(
        dialogTitle: String,
        buttonText: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        dev: UiDevice = device,
    ) {
        val title = waitFor(By.text(dialogTitle), timeoutMs, dev)
        assertNotNull("dialog '$dialogTitle' never appeared", title)
        var node = title!!.parent
        repeat(DIALOG_PARENT_DEPTH) {
            val current = node ?: throw AssertionError("button '$buttonText' not inside '$dialogTitle' dialog")
            val matches = findAllTextsInTree(current, buttonText)
            if (matches.isNotEmpty()) {
                // Prefer a clickable match or the bottom-most match so dialogs whose title equals
                // the confirm label (e.g. ConfirmDialog "Reset") click the action button, not the title.
                val target =
                    matches.lastOrNull { it.isClickable || it.parent?.isClickable == true }
                        ?: matches.maxByOrNull { it.visibleBounds.bottom }!!
                target.click()
                return
            }
            node = current.parent
        }
        throw AssertionError("button '$buttonText' not inside '$dialogTitle' dialog")
    }

    fun findTextInTree(
        root: UiObject2,
        text: String,
    ): UiObject2? = findAllTextsInTree(root, text).firstOrNull()

    fun findAllTextsInTree(
        root: UiObject2,
        text: String,
    ): List<UiObject2> {
        val results = mutableListOf<UiObject2>()
        val queue = ArrayDeque<UiObject2>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.text == text) results.add(node)
            queue.addAll(node.children)
        }
        return results
    }

    /**
     * Triggers the edit-list dialog for a list shown in the open drawer.
     *
     * Tries a touch long-press first; if Material3's `NavigationDrawerItem` swallows the touch
     * pointer, falls back to the item's `"Edit list"` custom accessibility action exposed by
     * `ViewDrawerContent`.
     */
    fun openEditListFromDrawer(
        listName: String,
        dev: UiDevice = device,
    ) {
        val item = scrollDrawerUntilFound(By.text(listName), dev)
        assertNotNull("drawer list '$listName' not found", item)
        item!!.longClick()
        if (dev.wait(Until.findObject(By.text("Edit list")), 2_000L) != null) return

        // If touch long-click triggered a normal click that closed the drawer, re-open it.
        if (dev.findObject(By.text("New list")) == null) {
            openDrawer(dev)
            assertNotNull(
                "drawer list '$listName' not found on retry",
                scrollDrawerUntilFound(By.text(listName), dev),
            )
        }
        val performed = performCustomAccessibilityAction(listName, "Edit list")
        assertTrue("could not invoke 'Edit list' action on drawer list '$listName'", performed)
        assertNotNull(
            "Edit list dialog never appeared for '$listName'",
            dev.wait(Until.findObject(By.text("Edit list")), CONTENT_TIMEOUT_MS),
        )
    }

    /** Performs a named custom accessibility action on the node (or ancestor) containing [nodeText]. */
    fun performCustomAccessibilityAction(
        nodeText: String,
        actionLabel: String,
    ): Boolean {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(nodeText)
        for (match in matches) {
            var current: AccessibilityNodeInfo? = match
            while (current != null) {
                val action = current.actionList.firstOrNull { it.label?.toString() == actionLabel }
                if (action != null) {
                    return current.performAction(action.id)
                }
                current = current.parent
            }
        }
        return false
    }

    /** Performs a horizontal swipe across the row body (staying clear of the trailing drag handle). */
    fun swipeRow(
        row: UiObject2,
        startToEnd: Boolean,
        dev: UiDevice = device,
    ) {
        val bounds = row.visibleBounds
        val y = bounds.centerY()
        val leftX = (dev.displayWidth * 10 / 100).coerceAtLeast(32)
        val rightX = (dev.displayWidth * 75 / 100).coerceAtMost(dev.displayWidth - 160)
        if (startToEnd) {
            dev.swipe(leftX, y, rightX, y, 20)
        } else {
            dev.swipe(rightX, y, leftX, y, 20)
        }
    }
}
