package com.vayunmathur.todo.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.ResultEffect
import com.vayunmathur.todo.R
import com.vayunmathur.todo.Route
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.data.newSyncId
import com.vayunmathur.todo.domain.Grocery
import com.vayunmathur.todo.domain.QuickAddParser
import com.vayunmathur.todo.domain.SortMode
import com.vayunmathur.todo.domain.TodoView
import com.vayunmathur.todo.platform.TodoListActions
import com.vayunmathur.todo.platform.TodoListUiState
import com.vayunmathur.todo.platform.TodoViewModel

/** Binds [TodoViewModel] and the nav back stack to the stateless [TodoListScreen]. */
@Composable
fun TodoListPage(
    backStack: NavBackStack<Route>,
    viewModel: TodoViewModel,
    route: Route.TodoList,
    onMenu: (() -> Unit)?,
) {
    val view = TodoView.fromKey(route.viewKey)
    val modelFlow = remember(viewModel, view) { viewModel.modelFor(view) }
    val model by modelFlow.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val lists by viewModel.lists.collectAsStateWithLifecycle()
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    val quickAddRequest by viewModel.quickAddRequest.collectAsStateWithLifecycle()
    val habitHeatmap by viewModel.aggregateHabitHeatmap.collectAsStateWithLifecycle()
    var bulkClearSignal by remember { mutableIntStateOf(0) }
    ResultEffect<Boolean>(BULK_RESULT_KEY) { bulkClearSignal++ }

    val actions = remember(backStack, viewModel, onMenu, view) {
        object : TodoListActions {
            override fun openTodo(id: Long) {
                backStack.pushOrReplace(Route.TodoDetail(id))
            }

            override fun createTodo() {
                backStack.pushOrReplace(Route.TodoDetail(0, newSyncId()))
            }

            override fun setSearchQuery(query: String) = viewModel.setSearchQuery(query)
            override fun openDrawer() {
                onMenu?.invoke()
            }

            override fun setSort(sort: SortMode) = viewModel.setSort(sort)
            override fun quickAdd(texts: List<String>) = viewModel.quickAdd(texts, view)
            override fun toggleDone(todo: Todo) = viewModel.toggleDone(todo)
            override fun delete(todos: List<Todo>) = viewModel.delete(todos)
            override fun restore(todos: List<Todo>) = viewModel.restore(todos)
            override fun upsertAll(todos: List<Todo>) = viewModel.upsertAll(todos)
            override fun complete(todos: List<Todo>) = viewModel.complete(todos)
            override fun move(todos: List<Todo>, listSyncId: String?) = viewModel.move(todos, listSyncId)
            override fun reschedule(todos: List<Todo>, dueAt: Long?) = viewModel.reschedule(todos, dueAt)
            override fun setPriority(todos: List<Todo>, priority: Int) = viewModel.setPriority(todos, priority)
            override fun openBulkMove(ids: List<Long>) {
                backStack.add(Route.BulkMoveDialog(ids))
            }

            override fun openBulkDate(ids: List<Long>) {
                backStack.add(Route.BulkDateDialog(ids))
            }
        }
    }

    val activeDetail = backStack.backStack.filterIsInstance<Route.TodoDetail>().lastOrNull()

    TodoListScreen(
        state = TodoListUiState(
            view = view,
            model = model.first,
            lists = lists,
            searchQuery = query,
            sort = sort,
            showAddButton = backStack.last() !is Route.TodoDetail,
            now = model.second,
            bulkClearSignal = bulkClearSignal,
            hasLoaded = hasLoaded,
            activeTodoId = activeDetail?.id?.takeIf { it != 0L },
            habitHeatmap = if (view == TodoView.Habits) habitHeatmap else null,
        ),
        actions = actions,
        extraActions = {
            if (view == TodoView.Grocery) {
                val context = LocalContext.current
                val shareTitle = stringResource(R.string.grocery_share_title)
                val openTitles = model.first.groups.flatMap { group -> group.rows.map { it.todo.title } }
                IconButton(
                    onClick = {
                        val text = Grocery.shareText(openTitles)
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, shareTitle)
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        ExternalIntents.launch(context, Intent.createChooser(send, shareTitle))
                    },
                    enabled = openTitles.isNotEmpty(),
                ) { IconShare() }
            }
        },
        quickAddLeading = { VoiceInputButton(onResult = viewModel::requestQuickAdd) },
        showMenu = onMenu != null,
    )

    quickAddRequest?.let { text ->
        QuickAddSheet(
            initialText = text,
            lists = remember(lists) { lists.map { QuickAddParser.ListName(it.syncId, it.name) } },
            onAdd = { texts -> viewModel.quickAdd(texts, view) },
            onDismiss = viewModel::clearQuickAddRequest,
        )
    }
}
