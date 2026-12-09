package com.vayunmathur.todo.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.todo.data.WearTodoStore
import com.vayunmathur.todo.sync.WearLinkBridge

/**
 * Watch todo entry: the phone app's navigation (view index -> task pages ->
 * task detail) rendered from the locally cached catalog/page snapshots, so
 * it works standalone. Watch-originated changes queue in the store and
 * flow back over the Watch conduit client; nothing here claims a phone write.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearTodoStore>(WearRoute.Home) {

    // No Bluetooth prompt here: the Watch app owns the conduit link
    // and its permission. With the Watch app absent the bridge stays
    // NotInstalled/Unavailable and the local store keeps working.
    override fun createStore() = WearTodoStore.get(this).also {
        WearLinkBridge.get(this)
        WearLinkBridge.publishWatchState(this)
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        when (val current = route) {
            WearRoute.Home -> WearTodoHomeScreen(
                store = store,
                onOpenPage = { navigate(WearRoute.Page(it)) },
                onQuickAdd = {
                    navigate(
                        WearRoute.QuickAdd(
                            pageKey = store.catalog.value.defaultViewKey,
                            fromHome = true,
                        ),
                    )
                },
            )
            is WearRoute.Page -> WearTodoPageScreen(
                store = store,
                pageKey = current.pageKey,
                onOpenTask = { navigate(WearRoute.TaskDetail(it, current.pageKey)) },
                onQuickAdd = { navigate(WearRoute.QuickAdd(current.pageKey)) },
                onBack = { navigate(WearRoute.Home) },
            )
            is WearRoute.TaskDetail -> WearTodoTaskScreen(
                store = store,
                syncId = current.syncId,
                pageKey = current.pageKey,
                onEdit = { navigate(WearRoute.EditTask(it, current.pageKey)) },
                onConfirmDelete = {
                    navigate(WearRoute.ConfirmDelete(it, current.pageKey))
                },
                onBack = { navigate(WearRoute.Page(current.pageKey)) },
            )
            is WearRoute.QuickAdd -> WearTodoQuickAddScreen(
                store = store,
                pageKey = current.pageKey,
                onDone = {
                    completeQuickAddNavigation(
                        fromHome = current.fromHome,
                        pageKey = current.pageKey,
                        navigate = navigate,
                    )
                },
            )
            is WearRoute.EditTask -> WearTodoEditScreen(
                store = store,
                syncId = current.syncId,
                pageKey = current.pageKey,
                onDone = {
                    navigate(WearRoute.TaskDetail(current.syncId, current.pageKey))
                },
            )
            is WearRoute.ConfirmDelete -> WearTodoConfirmDeleteScreen(
                store = store,
                syncId = current.syncId,
                pageKey = current.pageKey,
                onDone = { navigate(WearRoute.Page(current.pageKey)) },
                onCancel = {
                    navigate(WearRoute.TaskDetail(current.syncId, current.pageKey))
                },
            )
        }
    }
}

/**
 * After saving a quick-add, pop QuickAdd before opening the target page when
 * entered from [WearRoute.Home] so Back from the page returns to Home instead
 * of landing on a blank QuickAdd screen.
 */
internal fun completeQuickAddNavigation(
    fromHome: Boolean,
    pageKey: String,
    navigate: (WearRoute) -> Unit,
) {
    if (fromHome) {
        navigate(WearRoute.Home)
    }
    navigate(WearRoute.Page(pageKey))
}
