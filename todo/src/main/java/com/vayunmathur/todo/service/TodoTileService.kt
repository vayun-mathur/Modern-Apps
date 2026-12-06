package com.vayunmathur.todo.service

import android.content.Context
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.todo.data.WearTodoStore

/** Wear Tile for Todo: open count for the default view plus its top open task. */
class TodoTileService : MaTileService() {
    override val launchActivityName: String = "com.vayunmathur.todo.ui.WearMainActivity"

    override fun loadSnapshot(context: Context): TileSnapshot {
        val store = WearTodoStore.get(context)
        val catalog = store.catalog.value
        val tasks = store.pagesFor(catalog.defaultViewKey).flatMap { it.tasks }
        return todoTileSnapshot(catalog, tasks)
    }

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "Todo", primary = "3 open", secondary = "Buy milk")
}

/** Pure catalog+tasks mapping for the tile. */
fun todoTileSnapshot(catalog: WearTodoCatalog, tasks: List<WearTodoTask>): TileSnapshot {
    val view = catalog.views.firstOrNull { it.key == catalog.defaultViewKey } ?: catalog.views.firstOrNull()
    val open = view?.openCount ?: tasks.count { !it.done }
    if (open == 0) return TileSnapshot(appName = "Todo", primary = "All done", secondary = view?.title ?: "")
    val top = tasks.firstOrNull { !it.done }?.title ?: view?.title ?: ""
    return TileSnapshot(appName = "Todo", primary = "$open open", secondary = top)
}
