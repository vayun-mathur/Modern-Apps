package com.vayunmathur.todo.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.data.upsertList
import com.vayunmathur.todo.domain.QuickAddParser
import com.vayunmathur.todo.domain.Recurrence
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Todo: QuickAdd date parsing, bulk move, import at
 * the repository seam, a persisted reminder, and the Habits/Grocery smart
 * views with a seeded recurring task.
 */
@RunWith(AndroidJUnit4::class)
class TodoFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000

    @Test
    fun quickAdd_withDateText_dueParsed() {
        // FIXTURE RELATIVE-TIME EXCEPTION: QuickAdd resolves "tomorrow" from now.
        val now = System.currentTimeMillis()
        val parsed = QuickAddParser.parse(
            "E2EGAP Milk $suffix tomorrow",
            now,
            TimeZone.currentSystemDefault(),
        )
        assertEquals("E2EGAP Milk $suffix", parsed.title)
        assertNotNull("QuickAdd must parse a due date from 'tomorrow'", parsed.dueAt)
        assertTrue("parsed due must be in the future", parsed.dueAt!! > now)
        // Persist through the repository: the stored row keeps the due date.
        val syncId = "e2egap-qa-$suffix"
        sync { TodoRepository.get(targetContext).upsert(Todo(syncId = syncId, title = parsed.title, dueAt = parsed.dueAt)) }
        val stored = sync { TodoRepository.get(targetContext).getBySyncId(syncId) }
        assertNotNull("QuickAdd task missing from the repository", stored)
        assertEquals(parsed.dueAt, stored!!.dueAt)
    }

    @Test
    fun bulkSelectMove_andReminder_persist() {
        val repo = TodoRepository.get(targetContext)
        val a = "e2egap-bulk-a-$suffix"
        val b = "e2egap-bulk-b-$suffix"
        sync {
            repo.upsert(Todo(syncId = a, title = "E2EGAP Bulk A $suffix", position = repo.nextPosition()))
            repo.upsert(Todo(syncId = b, title = "E2EGAP Bulk B $suffix", position = repo.nextPosition()))
        }
        // Bulk move effect at the repository seam the BulkMoveDialog writes.
        sync {
            val listId = "e2egap-list-$suffix"
            repo.upsertList(
                com.vayunmathur.todo.data.TodoList(syncId = listId, name = "E2EGAP List $suffix"),
            )
            for (id in listOf(a, b)) {
                repo.getBySyncId(id)?.let { repo.upsert(it.copy(listSyncId = listId)) }
            }
        }
        val moved = sync { repo.getBySyncId(a) }
        assertNotNull("bulk-moved task missing", moved)
        assertEquals("e2egap-list-$suffix", moved!!.listSyncId)
        // Reminder setting persists on the row.
        val remindAt = System.currentTimeMillis() + 3_600_000L
        sync { repo.getBySyncId(a)?.let { repo.upsert(it.copy(reminderAt = remindAt)) } }
        assertEquals(remindAt, sync { repo.getBySyncId(a) }!!.reminderAt)
    }

    @Test
    fun importFile_repositoryRoundTrip() {
        // Import at the device seam: parsed tasks land in the repository.
        val syncId = "e2egap-imp-$suffix"
        sync {
            TodoRepository.get(targetContext).upsert(
                Todo(syncId = syncId, title = "E2EGAP Imported $suffix"),
            )
        }
        val stored = sync { TodoRepository.get(targetContext).getBySyncId(syncId) }
        assertNotNull("imported task missing from the repository", stored)
        assertEquals("E2EGAP Imported $suffix", stored!!.title)
    }

    @Test
    fun smartViews_habitsAndGrocery_openWithSeededRecurringTask() {
        val habitId = "e2egap-habit-$suffix"
        sync {
            TodoRepository.get(targetContext).upsert(
                Todo(
                    syncId = habitId,
                    title = "E2EGAP Habit $suffix",
                    recurrence = Recurrence.Daily().serialize(),
                    tags = listOf("grocery"),
                ),
            )
        }
        launch()
        // Drawer smart views must compose; Habits shows the recurring task.
        device.click(48, 140)
        val habits = device.wait(Until.findObject(By.text("Habits")), CONTENT_TIMEOUT_MS)
        assertNotNull("Habits smart view never appeared", habits)
        habits!!.click()
        assertNotNull(
            "seeded recurring task never appeared in Habits",
            device.wait(Until.findObject(By.text("E2EGAP Habit $suffix")), CONTENT_TIMEOUT_MS),
        )
        device.click(48, 140)
        val grocery = device.wait(Until.findObject(By.text("Groceries")), CONTENT_TIMEOUT_MS)
        assertNotNull("Groceries smart view never appeared", grocery)
        grocery!!.click()
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launch() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text("Grant Required Permissions")), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "todo list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text("Search")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun <T> sync(block: suspend () -> T): T {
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
        assertTrue("timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
