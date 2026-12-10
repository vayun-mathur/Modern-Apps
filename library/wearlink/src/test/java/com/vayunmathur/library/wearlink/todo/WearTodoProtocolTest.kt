package com.vayunmathur.library.wearlink.todo

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearTodoProtocolTest {

    private fun task(
        id: String,
        title: String = "Task $id",
        done: Boolean = false,
        dueAt: Long? = null,
        priority: Int = 0,
        reminderAt: Long? = null,
        subtasks: List<WearTodoSubtask> = emptyList(),
    ) = WearTodoTask(
        syncId = id,
        title = title,
        done = done,
        dueAt = dueAt,
        priority = priority,
        reminderAt = reminderAt,
        subtasks = subtasks,
    )

    @Test
    fun `ackedOpIds and reminderAt round-trip and decode legacy json cleanly`() {
        val catalog = WearTodoCatalog(
            generatedAtMillis = 1_000L,
            views = listOf(WearTodoViewEntry("today", "Today", "SMART", 1, 2)),
            ackedOpIds = listOf("op1", "op2"),
        )
        val encodedCatalog = WearTodoProtocol.json.encodeToString(catalog)
        assertEquals(catalog, WearTodoProtocol.json.decodeFromString<WearTodoCatalog>(encodedCatalog))

        val legacyCatalogJson = """{"generatedAtMillis":1000,"views":[{"key":"today","title":"Today"}]}"""
        val decodedLegacyCatalog = WearTodoProtocol.json.decodeFromString<WearTodoCatalog>(legacyCatalogJson)
        assertEquals(emptyList(), decodedLegacyCatalog.ackedOpIds)

        val snooze = WearTodoOp(
            kind = WearTodoOpKind.SNOOZE_HOUR,
            opId = "s1",
            syncId = "t1",
            pageKey = "today",
            reminderAt = 5_000_000L,
            createdAtMillis = 1_400_000L,
        )
        val encodedSnooze = WearTodoProtocol.json.encodeToString(snooze)
        assertEquals(snooze, WearTodoProtocol.json.decodeFromString<WearTodoOp>(encodedSnooze))

        val legacySnoozeJson = """{"kind":"SNOOZE_HOUR","opId":"s1","syncId":"t1"}"""
        val decodedLegacySnooze = WearTodoProtocol.json.decodeFromString<WearTodoOp>(legacySnoozeJson)
        assertNull(decodedLegacySnooze.reminderAt)
        assertEquals(0L, decodedLegacySnooze.createdAtMillis)
    }

    @Test
    fun `pagePath namespaces per pageKey and offset and isPagePath matches legacy and namespaced`() {
        val todayZero = WearTodoProtocol.pagePath("today", 0)
        val inboxZero = WearTodoProtocol.pagePath("inbox", 0)
        val listSlice = WearTodoProtocol.pagePath("list:work", 20)
        assertEquals("/todo/page/today/0", todayZero)
        assertEquals("/todo/page/inbox/0", inboxZero)
        assertEquals("/todo/page/list:work/20", listSlice)
        assertTrue(todayZero != inboxZero)
        assertTrue(WearTodoProtocol.isPagePath(WearTodoProtocol.PAGE_PATH))
        assertTrue(WearTodoProtocol.isPagePath(todayZero))
        assertTrue(WearTodoProtocol.isPagePath(listSlice))
        assertFalse(WearTodoProtocol.isPagePath(WearTodoProtocol.CATALOG_PATH))
        assertFalse(WearTodoProtocol.isPagePath("/todo/pages"))
    }

    @Test
    fun `buildWearCatalog and buildWearPage bound ackedOpIds to newest MAX_ACKED_OP_IDS`() {
        val manyAcks = (1..200).map { "op-$it" }
        val catalog = buildWearCatalog(
            views = listOf(WearTodoViewEntry("today", "Today")),
            generatedAtMillis = 1_000L,
            defaultViewKey = "today",
            ackedOpIds = manyAcks,
        )
        assertEquals(WearTodoProtocol.MAX_ACKED_OP_IDS, catalog.ackedOpIds.size)
        assertEquals("op-200", catalog.ackedOpIds.last())
        assertEquals("op-${200 - WearTodoProtocol.MAX_ACKED_OP_IDS + 1}", catalog.ackedOpIds.first())

        val page = buildWearPage(
            pageKey = "today",
            title = "Today",
            allTasks = listOf(task("t1")),
            offset = 0,
            generatedAtMillis = 1_000L,
            ackedOpIds = manyAcks,
        )
        assertEquals(WearTodoProtocol.MAX_ACKED_OP_IDS, page.ackedOpIds.size)
        assertEquals("op-200", page.ackedOpIds.last())
    }

    @Test
    fun `pendingOpsNotReflectedBy drops acked opIds unconditionally`() {
        val repeatingDone = WearTodoOp(WearTodoOpKind.SET_DONE, opId = "op-rep", syncId = "r1", done = true)
        val snooze = WearTodoOp(WearTodoOpKind.SNOOZE_HOUR, opId = "op-snz", syncId = "r1")
        val unacked = WearTodoOp(WearTodoOpKind.SET_DONE, opId = "op-other", syncId = "r2", done = true)
        val page = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = 2_000L,
            tasks = listOf(task("r1", done = false), task("r2", done = false)),
            ackedOpIds = listOf("op-rep", "op-snz"),
        )
        assertEquals(listOf(unacked), pendingOpsNotReflectedBy(listOf(repeatingDone, snooze, unacked), page))
    }

    @Test
    fun `pendingOpsNotReflectedBy requires field equality for SET_DONE and EDIT`() {
        val setDone = WearTodoOp(WearTodoOpKind.SET_DONE, opId = "o1", syncId = "a", done = true)
        val subDone = WearTodoOp(WearTodoOpKind.SET_DONE, opId = "o2", syncId = "sub1", done = true)
        val edit = WearTodoOp(
            WearTodoOpKind.EDIT,
            opId = "o3",
            syncId = "b",
            title = "New title",
            dueAt = 9_000L,
            priority = 2,
        )
        val clearDueEdit = WearTodoOp(WearTodoOpKind.EDIT, opId = "o4", syncId = "c", clearDue = true)

        val stalePage = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = 2_000L,
            tasks = listOf(
                task("a", done = false, subtasks = listOf(WearTodoSubtask("sub1", "Sub", done = false))),
                task("b", title = "Old title", dueAt = 1_000L, priority = 0),
                task("c", dueAt = 5_000L),
            ),
        )
        // Presence alone on a stale page must NOT drop unapplied ops.
        assertEquals(
            listOf(setDone, subDone, edit, clearDueEdit),
            pendingOpsNotReflectedBy(listOf(setDone, subDone, edit, clearDueEdit), stalePage),
        )

        val reflectedPage = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = 3_000L,
            tasks = listOf(
                task("a", done = true, subtasks = listOf(WearTodoSubtask("sub1", "Sub", done = true))),
                task("b", title = "New title", dueAt = 9_000L, priority = 2),
                task("c", dueAt = null),
            ),
        )
        assertEquals(
            emptyList(),
            pendingOpsNotReflectedBy(listOf(setDone, subDone, edit, clearDueEdit), reflectedPage),
        )
    }

    @Test
    fun `pendingOpsNotReflectedBy requires matching complete pageKey for DELETE`() {
        val deleteInbox = WearTodoOp(WearTodoOpKind.DELETE, opId = "d1", syncId = "x", pageKey = "inbox")
        val unrelatedToday = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = 2_000L,
            totalCount = 1,
            tasks = listOf(task("a")),
        )
        // An unrelated view must NOT drop an unapplied delete for another view.
        assertEquals(listOf(deleteInbox), pendingOpsNotReflectedBy(listOf(deleteInbox), unrelatedToday))

        val partialInbox = WearTodoPage(
            pageKey = "inbox",
            generatedAtMillis = 2_000L,
            offset = 0,
            totalCount = 25,
            tasks = listOf(task("a")),
        )
        assertEquals(listOf(deleteInbox), pendingOpsNotReflectedBy(listOf(deleteInbox), partialInbox))

        val completeInbox = WearTodoPage(
            pageKey = "inbox",
            generatedAtMillis = 2_000L,
            offset = 0,
            totalCount = 1,
            tasks = listOf(task("a")),
        )
        assertEquals(emptyList(), pendingOpsNotReflectedBy(listOf(deleteInbox), completeInbox))
    }

    @Test
    fun `pendingOpsNotReflectedBy drops SNOOZE on matching reminderAt, elapsed time, or TTL`() {
        val targetReminder = 10_000L
        val snooze = WearTodoOp(
            WearTodoOpKind.SNOOZE_HOUR,
            opId = "s1",
            syncId = "a",
            pageKey = "today",
            reminderAt = targetReminder,
            createdAtMillis = 1_000L,
        )
        val unapplied = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = 2_000L,
            tasks = listOf(task("a", reminderAt = null)),
        )
        assertEquals(listOf(snooze), pendingOpsNotReflectedBy(listOf(snooze), unapplied))

        val matched = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = 2_000L,
            tasks = listOf(task("a", reminderAt = targetReminder)),
        )
        assertEquals(emptyList(), pendingOpsNotReflectedBy(listOf(snooze), matched))

        val elapsed = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = targetReminder,
            tasks = listOf(task("a", reminderAt = null)),
        )
        assertEquals(emptyList(), pendingOpsNotReflectedBy(listOf(snooze), elapsed))

        val legacySnooze = WearTodoOp(
            WearTodoOpKind.SNOOZE_TOMORROW,
            opId = "s2",
            syncId = "a",
            pageKey = "today",
            createdAtMillis = 1_000L,
        )
        val ttlExpired = WearTodoPage(
            pageKey = "today",
            generatedAtMillis = 1_000L + WearTodoProtocol.PENDING_OP_TTL_MS,
            tasks = listOf(task("a")),
        )
        assertEquals(emptyList(), pendingOpsNotReflectedBy(listOf(legacySnooze), ttlExpired))
    }

    @Test
    fun `overlayPendingTasks trims edit titles, ignores blank titles, and removes deleted subtasks`() {
        val initial =
            listOf(
                task(
                    "t1",
                    title = "Original",
                    subtasks = listOf(WearTodoSubtask("sub1", "Keep"), WearTodoSubtask("sub2", "Remove")),
                ),
            )
        val ops =
            listOf(
                WearTodoOp(WearTodoOpKind.EDIT, syncId = "t1", title = "   "),
                WearTodoOp(WearTodoOpKind.EDIT, syncId = "t1", title = "  Trimmed  "),
                WearTodoOp(WearTodoOpKind.DELETE, syncId = "sub2"),
            )
        val overlaid = overlayPendingTasks(initial, ops)
        assertEquals("Trimmed", overlaid.single().title)
        assertEquals(listOf("sub1"), overlaid.single().subtasks.map { it.syncId })
    }
}
