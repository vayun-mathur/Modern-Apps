package com.vayunmathur.todo.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.DetailPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.todo.R
import com.vayunmathur.todo.Route
import com.vayunmathur.todo.data.TodoSettings
import com.vayunmathur.todo.data.newSyncId
import com.vayunmathur.todo.domain.TodoView
import com.vayunmathur.todo.platform.TodoViewModel
import com.vayunmathur.todo.ui.dialogs.DeleteListDialog
import com.vayunmathur.todo.ui.dialogs.DeleteTodoDialog
import com.vayunmathur.todo.ui.dialogs.ImportConfirmDialog
import com.vayunmathur.todo.ui.dialogs.ListEditDialog
import com.vayunmathur.todo.ui.dialogs.ListPickerDialog
import com.vayunmathur.todo.ui.dialogs.ListSectionPickerDialog
import com.vayunmathur.todo.ui.dialogs.TodoDatePickerDialog
import com.vayunmathur.todo.ui.dialogs.TodoTimePickerDialog
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalTime

private const val MINUTES_PER_HOUR = 60

internal fun EntryProviderScope<Route>.registerPrimaryEntries(
    backStack: NavBackStack<Route>,
    todoViewModel: TodoViewModel,
    shell: TodoShellState,
    defaultView: TodoView?,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        val searchQuery by todoViewModel.searchQuery.collectAsStateWithLifecycle()
        val sort by todoViewModel.sort.collectAsStateWithLifecycle()
        val lists by todoViewModel.lists.collectAsStateWithLifecycle()
        val title = defaultView?.let { viewTitle(it, lists) }
        TodoLoadingScreen(
            title = title,
            searchQuery = searchQuery,
            sort = sort,
            showMenu = !shell.permanent,
            onSearchQueryChange = todoViewModel::setSearchQuery,
            onOpenDrawer = shell::openDrawer,
            onSort = todoViewModel::setSort,
            onCreateTodo = { backStack.pushOrReplace(Route.TodoDetail(0, newSyncId())) },
        )
    }
    entry<Route.TodoList>(
        metadata =
            ListPage(
                detailPlaceholder = {
                    TodoDetailPlaceholder(
                        onCreateTodo = { backStack.pushOrReplace(Route.TodoDetail(0, newSyncId())) },
                    )
                },
            ),
    ) { route ->
        TodoListPage(
            backStack,
            todoViewModel,
            route,
            onMenu = if (shell.permanent) null else shell::openDrawer,
        )
    }
    entry<Route.TodoDetail>(metadata = ListDetailPage() + MorphPage()) {
        TodoDetailPage(backStack, todoViewModel, it)
    }
    entry<Route.Settings>(metadata = DetailPage()) {
        SettingsPage(backStack, todoViewModel)
    }
}

internal fun EntryProviderScope<Route>.registerListDialogs(
    backStack: NavBackStack<Route>,
    todoViewModel: TodoViewModel,
    shell: TodoShellState,
) {
    entry<Route.ListEditDialog>(metadata = DialogPage()) { route ->
        val lists by todoViewModel.lists.collectAsStateWithLifecycle()
        val list = lists.firstOrNull { it.syncId == route.listSyncId }
        ListEditDialog(
            list = list,
            onSave = { saved ->
                todoViewModel.saveList(saved)
                if (route.listSyncId == null) {
                    todoViewModel.clearSearchQuery()
                    backStack.reset(Route.TodoList(TodoView.InList(saved.syncId).key))
                    shell.closeDrawer()
                } else {
                    backStack.pop()
                }
            },
            onDelete =
                list?.let { existing ->
                    { backStack.add(Route.DeleteListDialog(existing.syncId)) }
                },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.DeleteListDialog>(metadata = DialogPage()) { route ->
        val lists by todoViewModel.lists.collectAsStateWithLifecycle()
        val list = lists.firstOrNull { it.syncId == route.listSyncId }
        DeleteListDialog(
            listName = list?.name.orEmpty(),
            onConfirm = {
                list?.let { todoViewModel.deleteList(it) }
                // Pop the delete dialog and any list-edit dialog under it.
                backStack.pop()
                if (backStack.last() is Route.ListEditDialog) backStack.pop()
                val current = backStack.backStack.filterIsInstance<Route.TodoList>().lastOrNull()
                if (current?.viewKey == TodoView.InList(route.listSyncId).key) {
                    backStack.reset(Route.TodoList(TodoView.Inbox.key))
                    shell.closeDrawer()
                }
            },
            onDismiss = { backStack.pop() },
        )
    }
}

internal fun EntryProviderScope<Route>.registerTodoDialogs(
    backStack: NavBackStack<Route>,
    todoViewModel: TodoViewModel,
) {
    entry<Route.DeleteTodoDialog>(metadata = DialogPage()) { route ->
        val todos by todoViewModel.todos.collectAsStateWithLifecycle()
        DeleteTodoDialog(
            onConfirm = {
                todos.firstOrNull { it.id == route.todoId }?.let {
                    todoViewModel.delete(listOf(it))
                }
                backStack.pop()
                if (backStack.last() is Route.TodoDetail) backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.MoveTodoDialog>(metadata = DialogPage()) { route ->
        val todos by todoViewModel.todos.collectAsStateWithLifecycle()
        val lists by todoViewModel.lists.collectAsStateWithLifecycle()
        val todo = todos.firstOrNull { it.id == route.todoId }
        ListSectionPickerDialog(
            lists = lists,
            currentList = todo?.listSyncId,
            currentSection = todo?.section,
            onPick = { listSyncId, section ->
                todo?.let {
                    todoViewModel.upsertAll(
                        listOf(it.copy(listSyncId = listSyncId, section = section)),
                    )
                }
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
}

internal fun EntryProviderScope<Route>.registerBulkDialogs(
    backStack: NavBackStack<Route>,
    todoViewModel: TodoViewModel,
) {
    entry<Route.BulkMoveDialog>(metadata = DialogPage()) { route ->
        val todos by todoViewModel.todos.collectAsStateWithLifecycle()
        val lists by todoViewModel.lists.collectAsStateWithLifecycle()
        val registry = LocalNavResultRegistry.current
        val scope = rememberCoroutineScope()
        ListPickerDialog(
            lists = lists,
            current = "",
            onPick = { listSyncId ->
                val selected = todos.filter { it.id in route.todoIds }
                todoViewModel.move(selected, listSyncId)
                scope.launch { registry.dispatchResult(BULK_RESULT_KEY, true) }
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
    entry<Route.BulkDateDialog>(metadata = DialogPage()) { route ->
        val todos by todoViewModel.todos.collectAsStateWithLifecycle()
        val registry = LocalNavResultRegistry.current
        val scope = rememberCoroutineScope()
        TodoDatePickerDialog(
            initial = null,
            onConfirm = { dueAt ->
                val selected = todos.filter { it.id in route.todoIds }
                todoViewModel.reschedule(selected, dueAt)
                scope.launch { registry.dispatchResult(BULK_RESULT_KEY, true) }
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
}

internal fun EntryProviderScope<Route>.registerSettingsDialogs(
    backStack: NavBackStack<Route>,
    todoViewModel: TodoViewModel,
) {
    entry<Route.ImportConfirmDialog>(metadata = DialogPage()) {
        val tasks by todoViewModel.importPreview.collectAsStateWithLifecycle()
        val messenger = rememberMessenger()
        val resources = LocalResources.current
        ImportConfirmDialog(
            tasks = tasks,
            onConfirm = {
                todoViewModel.import(tasks) { n ->
                    messenger.show(
                        resources.getQuantityString(R.plurals.imported, n, n),
                    )
                }
                todoViewModel.setImportPreview(emptyList())
                backStack.pop()
            },
            onDismiss = {
                todoViewModel.setImportPreview(emptyList())
                backStack.pop()
            },
        )
    }
    entry<Route.DigestTimeDialog>(metadata = DialogPage()) { route ->
        val clamped = TodoSettings.clampDigestMinutes(route.minutes)
        TodoTimePickerDialog(
            initial =
                LocalTime(
                    (clamped / MINUTES_PER_HOUR).toInt(),
                    (clamped % MINUTES_PER_HOUR).toInt(),
                ),
            onConfirm = { time ->
                todoViewModel.updateSettings {
                    setDigestMinutes(time.hour.toLong() * MINUTES_PER_HOUR + time.minute)
                }
                backStack.pop()
            },
            onDismiss = { backStack.pop() },
        )
    }
}
