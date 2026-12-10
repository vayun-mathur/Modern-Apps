package com.vayunmathur.todo.data

import com.vayunmathur.library.wearlink.WearBackStack
import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.library.wearlink.todo.WearTodoOp
import com.vayunmathur.library.wearlink.todo.WearTodoOpKind
import com.vayunmathur.library.wearlink.todo.WearTodoPage
import com.vayunmathur.library.wearlink.todo.WearTodoProtocol
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.library.wearlink.todo.WearTodoViewEntry
import com.vayunmathur.todo.domain.DueDates
import com.vayunmathur.todo.domain.Reminders
import com.vayunmathur.todo.sync.WearLinkBridge
import com.vayunmathur.todo.ui.WearRoute
import com.vayunmathur.todo.ui.completeQuickAddNavigation
import com.vayunmathur.todo.ui.resolveEditTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WearTodoStoreTest {

    private val tempDir: File = Files.createTempDirectory("wear-todo-store-test").toFile()
    private val fixedNow = DueDates.startOfDay(LocalDate(2026, 1, 15), TimeZone.UTC) + 12 * 3_600_000L

    @AfterTest
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun newStore(
        now: Long = fixedNow,
        tileUpdates: AtomicInteger = AtomicInteger(0),
        watchStatePublishes: AtomicInteger = AtomicInteger(0),
        pendingFlushes: AtomicInteger = AtomicInteger(0),
    ): WearTodoStore = WearTodoStore(
        catalogFile = File(tempDir, "catalog.json"),
        pagesFile = File(tempDir, "pages.json"),
        pendingFile = File(tempDir, "pending.json"),
        nowMillis = { now },
        timeZone = { TimeZone.UTC },
        ioDispatcher = Dispatchers.IO,
        onTileUpdate = { tileUpdates.incrementAndGet() },
        onWatchStateChanged = { watchStatePublishes.incrementAndGet() },
        onPendingQueued = { pendingFlushes.incrementAndGet() },
    )

    @Test
    fun `setPage drops stale higher-offset slices when offset 0 refreshes or totalCount shrinks`() = runTest {
        val store = newStore()
        val t0 = WearTodoTask(syncId = "t0", title = "Task 0")
        val t1 = WearTodoTask(syncId = "t1", title = "Task 1")
        val t2 = WearTodoTask(syncId = "t2", title = "Task 2")

        store.setPage(
            WearTodoPage(pageKey = "today", generatedAtMillis = 1_000L, offset = 0, totalCount = 25, tasks = listOf(t0)),
        )
        store.setPage(
            WearTodoPage(pageKey = "today", generatedAtMillis = 1_000L, offset = 20, totalCount = 25, tasks = listOf(t1)),
        )
        store.setPage(
            WearTodoPage(pageKey = "inbox", generatedAtMillis = 1_000L, offset = 0, totalCount = 1, tasks = listOf(t2)),
        )
        assertEquals(listOf(0, 20), store.pagesFor("today").map { it.offset })

        // Fresh offset-0 slice must invalidate older offset-20 slice for "today", leaving "inbox" intact.
        store.setPage(
            WearTodoPage(
                pageKey = "today",
                generatedAtMillis = 2_000L,
                offset = 0,
                totalCount = 24,
                tasks = listOf(t1),
            ),
        )
        assertEquals(listOf(0), store.pagesFor("today").map { it.offset })
        assertEquals(listOf("t1"), store.pagesFor("today").flatMap { it.tasks }.map { it.syncId })
        assertEquals(listOf(0), store.pagesFor("inbox").map { it.offset })

        // Add offset-20 and offset-40 slices; then an offset-20 slice with totalCount=30 drops offset-40.
        store.setPage(
            WearTodoPage(pageKey = "today", generatedAtMillis = 2_000L, offset = 20, totalCount = 45, tasks = listOf(t0)),
        )
        store.setPage(
            WearTodoPage(pageKey = "today", generatedAtMillis = 2_000L, offset = 40, totalCount = 45, tasks = listOf(t2)),
        )
        assertEquals(listOf(0, 20, 40), store.pagesFor("today").map { it.offset })

        store.setPage(
            WearTodoPage(pageKey = "today", generatedAtMillis = 3_000L, offset = 20, totalCount = 30, tasks = listOf(t0)),
        )
        assertEquals(listOf(0, 20), store.pagesFor("today").map { it.offset })
        store.awaitPersisted()
    }

    @Test
    fun `queue triggers immediate TodoTileService refresh and snooze stamps explicit reminderAt`() = runTest {
        val tileUpdates = AtomicInteger(0)
        val pendingFlushes = AtomicInteger(0)
        val store = newStore(tileUpdates = tileUpdates, pendingFlushes = pendingFlushes)

        store.setDone("a", done = true, pageKey = "today")
        assertEquals(1, tileUpdates.get())
        assertEquals(1, pendingFlushes.get())

        val hourSnooze = store.snooze("b", tomorrow = false, pageKey = "today")
        assertEquals(fixedNow + 3_600_000L, hourSnooze.reminderAt)
        assertEquals(2, tileUpdates.get())

        val tomorrowSnooze = store.snooze("c", tomorrow = true, pageKey = "today")
        assertEquals(
            DueDates.at(LocalDate(2026, 1, 16), Reminders.ALL_DAY_TIME, TimeZone.UTC),
            tomorrowSnooze.reminderAt,
        )
        assertEquals(3, tileUpdates.get())

        store.delete("d", pageKey = "today")
        assertEquals(4, tileUpdates.get())
        assertEquals("today", store.pendingOps.value.last().pageKey)

        // Catalog carrying ackedOpIds drops the acknowledged ops cleanly.
        val ackedIds = store.pendingOps.value.map { it.opId }
        store.setCatalog(
            WearTodoCatalog(
                generatedAtMillis = fixedNow + 1_000L,
                views = listOf(WearTodoViewEntry("today", "Today", "SMART", 0, 0)),
                ackedOpIds = ackedIds,
            ),
        )
        assertTrue(store.pendingOps.value.isEmpty())
        store.awaitPersisted()
    }

    @Test
    fun `concurrent mutations persist atomically off-main and reload cleanly`() = runTest {
        val store = newStore()
        val jobs = (1..20).map { i ->
            async(Dispatchers.Default) {
                store.setPage(
                    WearTodoPage(
                        pageKey = "list:$i",
                        title = "List $i",
                        generatedAtMillis = fixedNow + i,
                        totalCount = 1,
                        tasks = listOf(WearTodoTask(syncId = "task-$i", title = "Task $i")),
                    ),
                )
                store.quickAdd("Quick $i", pageKey = "list:$i")
            }
        }
        jobs.awaitAll()
        store.awaitPersisted()

        // No leftover .tmp files from AtomicJsonFile.
        val leftovers = tempDir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue(leftovers.isEmpty(), "expected no .tmp leftovers, found $leftovers")

        // Reloading from disk recovers every page and pending quick-add op.
        val reloaded = newStore()
        assertEquals(20, reloaded.pages.value.size)
        assertEquals(20, reloaded.pendingOps.value.size)
    }

    @Test
    fun `WearLinkBridge dispatchData handles legacy and namespaced multi-page paths without clobbering`() = runTest {
        val store = newStore()
        val todayPage = WearTodoPage(
            pageKey = "today",
            title = "Today",
            generatedAtMillis = 1_000L,
            totalCount = 1,
            tasks = listOf(WearTodoTask(syncId = "t1", title = "Today task")),
        )
        val inboxPage = WearTodoPage(
            pageKey = "inbox",
            title = "Inbox",
            generatedAtMillis = 1_000L,
            totalCount = 1,
            tasks = listOf(WearTodoTask(syncId = "t2", title = "Inbox task")),
        )
        val listPage = WearTodoPage(
            pageKey = "list:work",
            title = "Work",
            generatedAtMillis = 1_000L,
            totalCount = 1,
            tasks = listOf(WearTodoTask(syncId = "t3", title = "Work task")),
        )

        WearLinkBridge.dispatchData(
            store,
            WearTodoProtocol.pagePath("today", 0),
            WearTodoProtocol.json.encodeToString(todayPage).encodeToByteArray(),
        )
        WearLinkBridge.dispatchData(
            store,
            WearTodoProtocol.pagePath("inbox", 0),
            WearTodoProtocol.json.encodeToString(inboxPage).encodeToByteArray(),
        )
        WearLinkBridge.dispatchData(
            store,
            WearTodoProtocol.PAGE_PATH,
            WearTodoProtocol.json.encodeToString(listPage).encodeToByteArray(),
        )

        assertEquals(listOf("t1"), store.pagesFor("today").flatMap { it.tasks }.map { it.syncId })
        assertEquals(listOf("t2"), store.pagesFor("inbox").flatMap { it.tasks }.map { it.syncId })
        assertEquals(listOf("t3"), store.pagesFor("list:work").flatMap { it.tasks }.map { it.syncId })
        store.awaitPersisted()
    }

    @Test
    fun `resolveEditTask uses current pageKey with pending overlay and newest fallback`() {
        val staleInbox = WearTodoPage(
            pageKey = "inbox",
            generatedAtMillis = 1_000L,
            tasks = listOf(WearTodoTask(syncId = "t1", title = "Stale title", priority = 0)),
        )
        val freshToday = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = 5_000L,
            tasks = listOf(WearTodoTask(syncId = "t1", title = "Fresh title", priority = 1)),
        )
        val pagesMap = mapOf("inbox@0" to staleInbox, "today@0" to freshToday)
        val pendingEdit = WearTodoOp(
            kind = WearTodoOpKind.EDIT,
            opId = "e1",
            syncId = "t1",
            title = "Pending title",
            priority = 3,
        )

        val resolvedFromToday = resolveEditTask(pagesMap, listOf(pendingEdit), syncId = "t1", pageKey = "today")
        assertNotNull(resolvedFromToday)
        assertEquals("Pending title", resolvedFromToday.title)
        assertEquals(3, resolvedFromToday.priority)

        // When missing from requested pageKey, falls back to the newest page (today, not stale inbox).
        val resolvedFallback = resolveEditTask(pagesMap, emptyList(), syncId = "t1", pageKey = "priority")
        assertNotNull(resolvedFallback)
        assertEquals("Fresh title", resolvedFallback.title)
        assertEquals(1, resolvedFallback.priority)
    }

    @Test
    fun `completeQuickAddNavigation from Home pops QuickAdd before opening Page`() {
        val stack = WearBackStack<WearRoute>(WearRoute.Home)
        stack.navigate(WearRoute.QuickAdd(pageKey = "today", fromHome = true))
        assertEquals(listOf(WearRoute.Home, WearRoute.QuickAdd("today", fromHome = true)), stack.entries)

        completeQuickAddNavigation(fromHome = true, pageKey = "today", navigate = stack::navigate)
        assertEquals(listOf(WearRoute.Home, WearRoute.Page("today")), stack.entries)
        assertTrue(stack.pop())
        assertEquals(WearRoute.Home, stack.current)
        assertFalse(stack.pop())

        // From Page, QuickAdd unwinds back to that existing Page without duplicating it.
        stack.navigate(WearRoute.Page("inbox"))
        stack.navigate(WearRoute.QuickAdd(pageKey = "inbox", fromHome = false))
        completeQuickAddNavigation(fromHome = false, pageKey = "inbox", navigate = stack::navigate)
        assertEquals(listOf(WearRoute.Home, WearRoute.Page("inbox")), stack.entries)
    }

    @Test
    fun `consecutive offline edits merge fields, snoozes coalesce, and duplicate offset-0 keeps higher slices`() = runTest {
        val store = newStore()
        val due = DueDates.startOfDay(LocalDate(2026, 1, 20), TimeZone.UTC)
        store.edit(syncId = "t1", title = "Renamed", dueAt = due, clearDue = false, priority = 0, pageKey = "today")
        store.edit(syncId = "t1", title = null, dueAt = null, clearDue = false, priority = 2, pageKey = "today")
        val merged = store.pendingOps.value.single()
        assertEquals("Renamed", merged.title)
        assertEquals(due, merged.dueAt)
        assertFalse(merged.clearDue)
        assertEquals(2, merged.priority)

        // Snooze hour then snooze tomorrow coalesces to a single snooze op.
        store.snooze("t2", tomorrow = false, pageKey = "today")
        store.snooze("t2", tomorrow = true, pageKey = "today")
        val snoozes = store.pendingOps.value.filter { it.syncId == "t2" }
        assertEquals(1, snoozes.size)
        assertEquals(WearTodoOpKind.SNOOZE_TOMORROW, snoozes.single().kind)

        // Duplicate offset-0 replay with the same generatedAtMillis preserves cached offset-20 slice.
        store.setPage(WearTodoPage(pageKey = "all", generatedAtMillis = 1_000L, offset = 0, totalCount = 25))
        store.setPage(WearTodoPage(pageKey = "all", generatedAtMillis = 1_000L, offset = 20, totalCount = 25))
        store.setPage(WearTodoPage(pageKey = "all", generatedAtMillis = 1_000L, offset = 0, totalCount = 25))
        assertEquals(listOf(0, 20), store.pagesFor("all").map { it.offset })
        store.awaitPersisted()
    }
}
