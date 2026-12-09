package com.vayunmathur.todo.service

import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.library.wearlink.todo.WearTodoOp
import com.vayunmathur.library.wearlink.todo.WearTodoOpKind
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.library.wearlink.todo.WearTodoViewEntry
import com.vayunmathur.library.weartiles.TileLayout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TodoTileServiceTest {
    @Test
    fun launchActivityTargetsExportedMainActivity() {
        assertEquals("com.vayunmathur.todo.MainActivity", TodoTileService.LAUNCH_ACTIVITY_NAME)
    }

    @Test
    fun unsyncedCatalogReturnsEmptyState() {
        val tile = todoTileSnapshot(WearTodoCatalog(generatedAtMillis = 0L), emptyList())
        assertEquals("—", tile.primary)
        assertEquals("Open app to sync", tile.secondary)
    }

    @Test
    fun openCountAndTopTaskRender() {
        val catalog = WearTodoCatalog(
            generatedAtMillis = 1L,
            defaultViewKey = "today",
            views = listOf(WearTodoViewEntry(key = "today", title = "Today", openCount = 3, totalCount = 5)),
        )
        val tasks = listOf(
            WearTodoTask(syncId = "a", title = "Done one", done = true),
            WearTodoTask(syncId = "b", title = "Buy milk", done = false),
        )
        val tile = todoTileSnapshot(catalog, tasks)
        assertEquals("3 open", tile.primary)
        assertEquals("Buy milk", tile.secondary)
        assertTrue(
            TileLayout.build(tile, "com.vayunmathur.todo", TodoTileService.LAUNCH_ACTIVITY_NAME)
                .toString()
                .contains("Buy milk"),
        )
    }

    @Test
    fun mismatchedDefaultViewKeyResolvesFirstView() {
        val catalog = WearTodoCatalog(
            generatedAtMillis = 1L,
            defaultViewKey = "missing",
            views = listOf(WearTodoViewEntry(key = "inbox", title = "Inbox", openCount = 2, totalCount = 2)),
        )
        assertEquals("inbox", resolveTodoTileView(catalog)?.key)
    }

    @Test
    fun pendingOpsOverlayUpdatesCountAndTopTask() {
        val catalog = WearTodoCatalog(
            generatedAtMillis = 1L,
            defaultViewKey = "today",
            views = listOf(WearTodoViewEntry(key = "today", title = "Today", openCount = 2, totalCount = 2)),
        )
        val tasks = listOf(
            WearTodoTask(syncId = "a", title = "Buy milk", done = false),
            WearTodoTask(syncId = "b", title = "Call mom", done = false),
        )
        val doneTop = todoTileSnapshot(
            catalog,
            tasks,
            pendingOps = listOf(WearTodoOp(WearTodoOpKind.SET_DONE, opId = "op1", syncId = "a", done = true)),
        )
        assertEquals("1 open", doneTop.primary)
        assertEquals("Call mom", doneTop.secondary)

        val editedTop = todoTileSnapshot(
            catalog,
            tasks,
            pendingOps = listOf(
                WearTodoOp(WearTodoOpKind.DELETE, opId = "op2", syncId = "a"),
                WearTodoOp(WearTodoOpKind.EDIT, opId = "op3", syncId = "b", title = "Call parents"),
            ),
        )
        assertEquals("1 open", editedTop.primary)
        assertEquals("Call parents", editedTop.secondary)

        val allDoneViaPending = todoTileSnapshot(
            catalog,
            tasks,
            pendingOps = listOf(
                WearTodoOp(WearTodoOpKind.SET_DONE, opId = "op4", syncId = "a", done = true),
                WearTodoOp(WearTodoOpKind.DELETE, opId = "op5", syncId = "b"),
            ),
        )
        assertEquals("All done", allDoneViaPending.primary)
    }

    @Test
    fun zeroOpenIsAllDone() {
        val catalog = WearTodoCatalog(
            generatedAtMillis = 1L,
            views = listOf(WearTodoViewEntry(key = "today", title = "Today", openCount = 0)),
        )
        assertEquals("All done", todoTileSnapshot(catalog, emptyList()).primary)
    }
}
