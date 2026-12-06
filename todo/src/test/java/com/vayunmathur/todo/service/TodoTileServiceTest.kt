package com.vayunmathur.todo.service

import com.vayunmathur.library.weartiles.TileLayout
import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.library.wearlink.todo.WearTodoViewEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TodoTileServiceTest {
    @Test
    fun openCountAndTopTaskRender() {
        val catalog = WearTodoCatalog(
            generatedAtMillis = 1L, defaultViewKey = "today",
            views = listOf(WearTodoViewEntry(key = "today", title = "Today", openCount = 3, totalCount = 5)),
        )
        val tasks = listOf(
            WearTodoTask(syncId = "a", title = "Done one", done = true),
            WearTodoTask(syncId = "b", title = "Buy milk", done = false),
        )
        val tile = todoTileSnapshot(catalog, tasks)
        assertEquals("3 open", tile.primary)
        assertEquals("Buy milk", tile.secondary)
        assertTrue(TileLayout.build(tile, "com.vayunmathur.todo", "X").toString().contains("Buy milk"))
    }

    @Test
    fun zeroOpenIsAllDone() {
        val catalog = WearTodoCatalog(views = listOf(WearTodoViewEntry(key = "today", title = "Today", openCount = 0)))
        assertEquals("All done", todoTileSnapshot(catalog, emptyList()).primary)
    }
}
