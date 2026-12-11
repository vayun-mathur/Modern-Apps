package com.vayunmathur.todo.service

import android.content.Context
import com.vayunmathur.library.wearlink.todo.WearTodoCatalog
import com.vayunmathur.library.wearlink.todo.WearTodoOp
import com.vayunmathur.library.wearlink.todo.WearTodoTask
import com.vayunmathur.library.wearlink.todo.WearTodoViewEntry
import com.vayunmathur.library.wearlink.todo.overlayPendingTasks
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import com.vayunmathur.todo.data.WearTodoStore
import com.vayunmathur.todo.sync.WearLinkBridge

/** Wear Tile for Todo: open count for the default view plus its top open task. */
class TodoTileService : MaTileService() {
    override val launchActivityName: String = LAUNCH_ACTIVITY_NAME

    override fun onCreate() {
        super.onCreate()
        WearLinkBridge.get(this)
    }

    override fun loadSnapshot(context: Context): TileSnapshot {
        WearLinkBridge.get(context)
        val store = WearTodoStore.get(context)
        val catalog = store.catalog.value
        if (catalog.generatedAtMillis == 0L) return TileSnapshot.empty("Todo")
        val view = resolveTodoTileView(catalog)
        val tasks = store.pagesFor(view?.key ?: catalog.defaultViewKey)
            .flatMap { it.tasks }
            .distinctBy { it.syncId }
        return todoTileSnapshot(catalog, tasks, store.pendingOps.value)
    }

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "Todo", primary = "3 open", secondary = "Buy milk")

    /** Activity launch target for tapping the Wear Todo tile. */
    companion object {
        const val LAUNCH_ACTIVITY_NAME: String = "com.vayunmathur.todo.MainActivity"
    }
}

/** Resolve the catalog view the tile displays: `defaultViewKey` if present, else first view. */
fun resolveTodoTileView(catalog: WearTodoCatalog): WearTodoViewEntry? =
    catalog.views.firstOrNull { it.key == catalog.defaultViewKey } ?: catalog.views.firstOrNull()

/** Pure catalog+tasks+pending-ops mapping for the tile. */
fun todoTileSnapshot(
    catalog: WearTodoCatalog,
    tasks: List<WearTodoTask>,
    pendingOps: List<WearTodoOp> = emptyList(),
): TileSnapshot {
    if (catalog.generatedAtMillis == 0L) return TileSnapshot.empty("Todo")
    val view = resolveTodoTileView(catalog)
    val rawOpenInPages = tasks.count { !it.done }
    val overlaid = overlayPendingTasks(tasks, pendingOps)
    val overlaidOpenInPages = overlaid.count { !it.done }
    val openDelta = overlaidOpenInPages - rawOpenInPages
    val open = if (view != null) {
        (view.openCount + openDelta).coerceAtLeast(overlaidOpenInPages).coerceAtLeast(0)
    } else {
        overlaidOpenInPages
    }
    if (open == 0) return TileSnapshot(appName = "Todo", primary = "All done", secondary = view?.title ?: "")
    val top = overlaid.firstOrNull { !it.done }?.title ?: view?.title ?: ""
    return TileSnapshot(appName = "Todo", primary = "$open open", secondary = top)
}
