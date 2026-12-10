package com.vayunmathur.todo.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.wearlink.todo.WearTodoOp
import com.vayunmathur.library.wearlink.todo.WearTodoOpKind
import com.vayunmathur.todo.data.TestTodoRepository
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.data.upsertList
import com.vayunmathur.todo.domain.DueDates
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Phone-side application of watch ops against a real in-memory repository. */
@RunWith(RobolectricTestRunner::class)
class WearTodoApplyTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val harness = lazy { TestTodoRepository.create(context) }
    private val repo: TodoRepository get() = harness.value.repository
    private val sync: WearTodoSync get() { harness.value; return WearTodoSync.get(context) }

    @AfterTest fun tearDown() {
        if (harness.isInitialized()) {
            WearTodoSync.get(context).resetStateForTest()
            harness.value.close()
        }
    }

    private val zone = TimeZone.UTC
    private val now: Long = DueDates.startOfDay(LocalDate(2026, 1, 15), zone) + 12 * 3_600_000L

    @Test fun setDoneCompletesAndUncompleteReopens() = runTest {
        repo.upsert(Todo(syncId = "a", title = "A"))
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(WearTodoOpKind.SET_DONE, syncId = "a", done = true), now, zone,
            ),
        )
        assertTrue(repo.getBySyncId("a")!!.done)
        assertEquals(now, repo.getBySyncId("a")!!.completedAt)
        // Idempotent repeat changes nothing.
        assertFalse(
            sync.applyWearOp(
                WearTodoOp(WearTodoOpKind.SET_DONE, syncId = "a", done = true), now, zone,
            ),
        )
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(WearTodoOpKind.SET_DONE, syncId = "a", done = false), now, zone,
            ),
        )
        assertFalse(repo.getBySyncId("a")!!.done)
        assertEquals(null, repo.getBySyncId("a")!!.completedAt)
    }

    @Test fun completingRepeatingTaskRollsForwardAndReopensSubtasks() = runTest {
        // Completion.complete runs in the system zone (as on device), so seed
        // and expect in that zone rather than the test's UTC zone.
        val sysZone = TimeZone.currentSystemDefault()
        val sysNow = DueDates.startOfDay(LocalDate(2026, 1, 15), sysZone) + 12 * 3_600_000L
        val due = DueDates.startOfDay(LocalDate(2026, 1, 14), sysZone)
        repo.upsert(
            Todo(syncId = "r", title = "Water plants", dueAt = due, recurrence = "FREQ=DAILY"),
        )
        repo.upsert(Todo(syncId = "sub", title = "Sub", parentSyncId = "r", done = true))
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(WearTodoOpKind.SET_DONE, syncId = "r", done = true), sysNow, sysZone,
            ),
        )
        val rolled = repo.getBySyncId("r")!!
        assertFalse(rolled.done, "repeating task must roll forward, not finish")
        assertEquals(
            DueDates.startOfDay(LocalDate(2026, 1, 16), sysZone),
            rolled.dueAt,
        )
        assertEquals(sysNow, rolled.completedAt)
        assertFalse(repo.getBySyncId("sub")!!.done, "subtasks reopen on roll-forward")
    }

    @Test fun snoozeSetsReminderLikeNotificationAction() = runTest {
        repo.upsert(Todo(syncId = "a", title = "A"))
        assertTrue(
            sync.applyWearOp(WearTodoOp(WearTodoOpKind.SNOOZE_HOUR, syncId = "a"), now, zone),
        )
        assertEquals(now + 3_600_000L, repo.getBySyncId("a")!!.reminderAt)
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(WearTodoOpKind.SNOOZE_TOMORROW, syncId = "a"), now, zone,
            ),
        )
        assertEquals(
            DueDates.at(
                LocalDate(2026, 1, 16),
                com.vayunmathur.todo.domain.Reminders.ALL_DAY_TIME,
                zone,
            ),
            repo.getBySyncId("a")!!.reminderAt,
        )
    }

    @Test fun quickAddIsParsedOnPhone() = runTest {
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(
                    WearTodoOpKind.QUICK_ADD,
                    syncId = "w1",
                    text = "Buy milk tomorrow !1",
                    pageKey = "inbox",
                ),
                now,
                zone,
            ),
        )
        val created = repo.getBySyncId("w1")
        assertNotNull(created)
        assertEquals("Buy milk", created.title)
        assertEquals(1, created.priority)
        assertEquals(DueDates.startOfDay(LocalDate(2026, 1, 16), zone), created.dueAt)
    }

    @Test fun editChangesTitleDueAndPriorityAndDeleteTombstones() = runTest {
        repo.upsert(Todo(syncId = "a", title = "Old"))
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(
                    WearTodoOpKind.EDIT,
                    syncId = "a",
                    title = "New title",
                    dueAt = DueDates.startOfDay(LocalDate(2026, 1, 20), zone),
                    priority = 3,
                ),
                now,
                zone,
            ),
        )
        val edited = repo.getBySyncId("a")!!
        assertEquals("New title", edited.title)
        assertEquals(3, edited.priority)
        assertEquals(DueDates.startOfDay(LocalDate(2026, 1, 20), zone), edited.dueAt)
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(WearTodoOpKind.EDIT, syncId = "a", clearDue = true), now, zone,
            ),
        )
        assertEquals(null, repo.getBySyncId("a")!!.dueAt)
        assertTrue(
            sync.applyWearOp(WearTodoOp(WearTodoOpKind.DELETE, syncId = "a"), now, zone),
        )
        assertTrue(repo.getBySyncId("a")!!.deleted)
        assertFalse(
            sync.applyWearOp(WearTodoOp(WearTodoOpKind.DELETE, syncId = "missing"), now, zone),
        )
    }

    @Test fun editDueShiftsReminderAlongWithDueDate() = runTest {
        val due = DueDates.startOfDay(LocalDate(2026, 1, 20), zone)
        val reminder = due - 30 * 60_000L
        repo.upsert(Todo(syncId = "a", title = "A", dueAt = due, dueAllDay = false, reminderAt = reminder))
        val newDue = DueDates.startOfDay(LocalDate(2026, 1, 27), zone)
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(WearTodoOpKind.EDIT, syncId = "a", dueAt = newDue), now, zone,
            ),
        )
        val edited = repo.getBySyncId("a")!!
        assertEquals(newDue, edited.dueAt)
        assertEquals(reminder + (newDue - due), edited.reminderAt)
    }

    @Test fun pageSnapshotPagesThroughView() = runTest {
        repeat(25) { repo.upsert(Todo(syncId = "t$it", title = "Task $it", position = it.toDouble())) }
        val first = sync.buildPage(
            com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("all", 0), now,
        )
        assertEquals(25, first.totalCount)
        assertEquals(20, first.tasks.size)
        assertTrue(first.hasMore)
        val second = sync.buildPage(
            com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("all", first.nextOffset), now,
        )
        assertEquals(5, second.tasks.size)
        assertFalse(second.hasMore)
        val catalog = sync.buildCatalog(now)
        assertTrue(catalog.views.any { it.key == "today" && it.title == "Today" })
        assertTrue(catalog.defaultViewKey.isNotBlank())
    }

    @Test fun quickAddIsIdempotentOnSyncIdAndEchoesAckedOpIds() = runTest {
        val firstOp = WearTodoOp(
            WearTodoOpKind.QUICK_ADD,
            opId = "qa-1",
            syncId = "dup-sync-id",
            text = "Buy coffee",
            pageKey = "inbox",
        )
        assertTrue(sync.applyWearOp(firstOp, now, zone))
        // Replay with a different opId (simulating phone restart losing in-memory opId cache)
        // must still be idempotent on syncId and never insert a duplicate Room row.
        val replayOp = firstOp.copy(opId = "qa-2")
        assertFalse(sync.applyWearOp(replayOp, now, zone))
        val matching = repo.getAll().filter { it.syncId == "dup-sync-id" }
        assertEquals(1, matching.size)
        val catalog = sync.buildCatalog(now)
        assertTrue("qa-1" in catalog.ackedOpIds)
        assertTrue("qa-2" in catalog.ackedOpIds)
    }

    @Test fun repeatingTaskSetDoneDedupedByOpIdNeverDoubleRolls() = runTest {
        val sysZone = TimeZone.currentSystemDefault()
        val sysNow = DueDates.startOfDay(LocalDate(2026, 1, 15), sysZone) + 12 * 3_600_000L
        val due = DueDates.startOfDay(LocalDate(2026, 1, 14), sysZone)
        repo.upsert(
            Todo(syncId = "rep", title = "Daily habit", dueAt = due, recurrence = "FREQ=DAILY"),
        )
        val op = WearTodoOp(WearTodoOpKind.SET_DONE, opId = "rep-op-1", syncId = "rep", done = true)
        assertTrue(sync.applyWearOp(op, sysNow, sysZone))
        val rolledOnceDue = repo.getBySyncId("rep")!!.dueAt
        assertEquals(DueDates.startOfDay(LocalDate(2026, 1, 16), sysZone), rolledOnceDue)

        // Replaying the same opId must NOT roll forward a second time.
        assertFalse(sync.applyWearOp(op, sysNow + 60_000L, sysZone))
        assertEquals(rolledOnceDue, repo.getBySyncId("rep")!!.dueAt)
        val page = sync.buildPage(
            com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("all", 0),
            sysNow,
        )
        assertTrue("rep-op-1" in page.ackedOpIds)
    }

    @Test fun snoozeDedupedByOpIdAndExplicitReminderAtNeverResnoozes() = runTest {
        repo.upsert(Todo(syncId = "s", title = "Call dentist"))
        val explicitTarget = now + 3_600_000L
        val op = WearTodoOp(
            WearTodoOpKind.SNOOZE_HOUR,
            opId = "snz-1",
            syncId = "s",
            reminderAt = explicitTarget,
        )
        assertTrue(sync.applyWearOp(op, now, zone))
        assertEquals(explicitTarget, repo.getBySyncId("s")!!.reminderAt)

        // Replay with same opId at a later time does nothing.
        assertFalse(sync.applyWearOp(op, now + 900_000L, zone))
        assertEquals(explicitTarget, repo.getBySyncId("s")!!.reminderAt)

        // Even after losing in-memory opId cache (phone restart), explicit reminderAt stays idempotent.
        sync.resetStateForTest()
        assertFalse(sync.applyWearOp(op, now + 1_800_000L, zone))
        assertEquals(explicitTarget, repo.getBySyncId("s")!!.reminderAt)
        assertTrue("snz-1" in sync.ackedOpIdsSnapshot())
    }

    @Test fun editWithoutDueChangePreservesTimedTaskDueAllDayFalse() = runTest {
        val timedDue = DueDates.startOfDay(LocalDate(2026, 1, 20), zone) + 15 * 3_600_000L
        repo.upsert(Todo(syncId = "timed", title = "Flight", dueAt = timedDue, dueAllDay = false, priority = 1))

        // Unrelated edit (title + priority only, dueAt = null, clearDue = false) preserves dueAllDay = false.
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(WearTodoOpKind.EDIT, opId = "e1", syncId = "timed", title = "Flight 42", priority = 2),
                now,
                zone,
            ),
        )
        val afterTitle = repo.getBySyncId("timed")!!
        assertEquals("Flight 42", afterTitle.title)
        assertEquals(timedDue, afterTitle.dueAt)
        assertFalse(afterTitle.dueAllDay)

        // Even if an older watch sends the unchanged dueAt timestamp, dueAllDay stays false.
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(
                    WearTodoOpKind.EDIT,
                    opId = "e2",
                    syncId = "timed",
                    dueAt = timedDue,
                    priority = 3,
                ),
                now,
                zone,
            ),
        )
        val afterUnchangedDue = repo.getBySyncId("timed")!!
        assertEquals(timedDue, afterUnchangedDue.dueAt)
        assertFalse(afterUnchangedDue.dueAllDay)
    }

    @Test fun buildCatalogComputesAllViewOpenCountAndPerViewTotals() = runTest {
        val sysZone = TimeZone.currentSystemDefault()
        val sysNow = DueDates.startOfDay(LocalDate(2026, 1, 15), sysZone) + 12 * 3_600_000L
        val todayDue = DueDates.startOfDay(LocalDate(2026, 1, 15), sysZone)
        val futureDue = DueDates.startOfDay(LocalDate(2026, 1, 20), sysZone)
        repo.upsertList(com.vayunmathur.todo.data.TodoList(syncId = "work", name = "Work"))
        repo.upsert(Todo(syncId = "t1", title = "Inbox open", dueAt = todayDue))
        repo.upsert(Todo(syncId = "t2", title = "Work priority", listSyncId = "work", priority = 1, dueAt = futureDue))
        repo.upsert(Todo(syncId = "t3", title = "Inbox done", done = true, completedAt = sysNow))
        repo.upsert(Todo(syncId = "sub1", title = "Subtask", parentSyncId = "t1"))

        val catalog = sync.buildCatalog(sysNow)
        val byKey = catalog.views.associateBy { it.key }
        val allEntry = byKey.getValue("all")
        assertEquals(2, allEntry.openCount, "All tasks openCount must count open top-level tasks")
        assertEquals(3, allEntry.totalCount, "All tasks totalCount must count all top-level tasks")

        val inboxEntry = byKey.getValue("inbox")
        assertEquals(1, inboxEntry.openCount)
        assertEquals(
            sync.buildPage(com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("inbox", 0), sysNow).totalCount,
            inboxEntry.totalCount,
        )

        val todayEntry = byKey.getValue("today")
        assertEquals(1, todayEntry.openCount)
        assertEquals(
            sync.buildPage(com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("today", 0), sysNow).totalCount,
            todayEntry.totalCount,
        )

        val priorityEntry = byKey.getValue("priority")
        assertEquals(1, priorityEntry.openCount)
        assertEquals(
            sync.buildPage(com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("priority", 0), sysNow).totalCount,
            priorityEntry.totalCount,
        )

        val completedEntry = byKey.getValue("completed")
        assertEquals(0, completedEntry.openCount)
        assertEquals(1, completedEntry.totalCount)
    }

    @Test fun trackedPagesFallBackToDefaultViewWhenEmptyAndKeepLoadedOffsets() = runTest {
        sync.resetStateForTest()
        val fallback = sync.resolvePagesToPublish()
        assertEquals(1, fallback.size)
        assertEquals(0, fallback.first().offset)

        sync.trackPageRequest(com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("inbox", 0))
        sync.trackPageRequest(com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("inbox", 20))
        val afterPaging = sync.resolvePagesToPublish()
        assertEquals(
            listOf(
                com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("inbox", 0),
                com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("inbox", 20),
            ),
            afterPaging,
        )

        // Fresh offset-0 request resets higher tracked offsets for that view.
        sync.trackPageRequest(com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("inbox", 0))
        assertEquals(
            listOf(com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("inbox", 0)),
            sync.resolvePagesToPublish(),
        )
    }

    @Test fun quickAddInTaggedViewDeduplicatesTagAndCatalogMatchesDeferredPageCounts() = runTest {
        assertTrue(
            sync.applyWearOp(
                WearTodoOp(
                    WearTodoOpKind.QUICK_ADD,
                    opId = "qa-tag",
                    syncId = "tag-dedup",
                    text = "Buy paper #Work",
                    pageKey = "tag:work",
                ),
                now,
                zone,
            ),
        )
        assertEquals(listOf("work"), repo.getBySyncId("tag-dedup")!!.tags)

        // A deferred tagged task (startAt > now) is hidden in the tag view page, so catalog count matches.
        repo.upsert(Todo(syncId = "deferred-tag", title = "Later", tags = listOf("work"), startAt = now + 86_400_000L))
        val catalog = sync.buildCatalog(now)
        val tagEntry = catalog.views.single { it.key == "tag:work" }
        val page = sync.buildPage(com.vayunmathur.library.wearlink.todo.WearTodoPageRequest("tag:work", 0), now)
        assertEquals(1, tagEntry.openCount)
        assertEquals(page.totalCount, tagEntry.totalCount)
    }
}
