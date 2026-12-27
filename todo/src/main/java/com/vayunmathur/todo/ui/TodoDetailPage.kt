package com.vayunmathur.todo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.localeFirstDayOfWeek
import com.vayunmathur.todo.Route
import com.vayunmathur.todo.data.Todo
import com.vayunmathur.todo.domain.DueDates
import com.vayunmathur.todo.domain.HabitHeatmap
import com.vayunmathur.todo.domain.Recurrence
import com.vayunmathur.todo.domain.TodoQuery
import com.vayunmathur.todo.domain.TodoView
import com.vayunmathur.todo.platform.TodoActions
import com.vayunmathur.todo.platform.TodoUiState
import com.vayunmathur.todo.platform.TodoViewModel
import com.vayunmathur.todo.platform.parseHabitLogDates
import kotlinx.datetime.TimeZone

/** Binds a [TodoEditor][com.vayunmathur.todo.platform.TodoEditor] session to the stateless [TodoDetailScreen]. */
@Composable
fun TodoDetailPage(backStack: NavBackStack<Route>, viewModel: TodoViewModel, route: Route.TodoDetail) {
    // A new task's template (list/tag/date) comes from the list route under this detail.
    val currentView = backStack.backStack.filterIsInstance<Route.TodoList>().lastOrNull()
        ?.let { TodoView.fromKey(it.viewKey) } ?: TodoView.Inbox
    val editor = remember(route, currentView) { viewModel.openEditor(route.id, route.newSyncId, currentView) }
    DisposableEffect(editor) { onDispose { editor.close() } }
    val todo by editor.state.collectAsStateWithLifecycle()
    val subtasks by editor.subtasks.collectAsStateWithLifecycle(emptyList())
    val lists by viewModel.lists.collectAsStateWithLifecycle()
    val allTodos by viewModel.todos.collectAsStateWithLifecycle()
    val habitLogs by viewModel.habitLogs.collectAsStateWithLifecycle()

    val actions = remember(backStack, editor) {
        object : TodoActions {
            override fun back() { backStack.pop() }
            override fun update(transform: (Todo) -> Todo) = editor.update(transform)
            override fun setDone(done: Boolean) = editor.setDone(done)
            override fun addSubtask(title: String) = editor.addSubtask(title)
            override fun updateSubtask(subtask: Todo) = viewModel.upsertAll(listOf(subtask))
            override fun toggleSubtask(subtask: Todo) = viewModel.toggleDone(subtask)
            override fun deleteSubtask(subtask: Todo) = viewModel.delete(listOf(subtask))
            override fun duplicate() = editor.duplicate { id -> backStack.setLast(Route.TodoDetail(id)) }
            override fun deleteTodo() {
                editor.delete()
                backStack.pop()
            }
            override fun openDeleteConfirm() {
                val id = editor.state.value?.id ?: route.id
                if (id == 0L) {
                    editor.delete()
                    backStack.pop()
                } else {
                    backStack.add(Route.DeleteTodoDialog(id))
                }
            }
            override fun openMoveToList() {
                editor.flushAndRun { id -> backStack.add(Route.MoveTodoDialog(id)) }
            }
        }
    }

    val current = todo ?: return
    val excluded = remember(current.syncId, subtasks) { subtasks.map { it.syncId }.toSet() + current.syncId }
    val today = DueDates.localDate(System.currentTimeMillis(), TimeZone.currentSystemDefault())
    val firstDay = HabitHeatmap.dayOfWeekFromIso(localeFirstDayOfWeek())
    val habitHeatmap = remember(current.syncId, current.recurrence, habitLogs, today, firstDay) {
        val recurrence = Recurrence.parse(current.recurrence) ?: return@remember null
        val dates = parseHabitLogDates(habitLogs)[current.syncId].orEmpty()
        HabitHeatmap.forHabit(recurrence, dates, today, firstDayOfWeek = firstDay)
    }
    TodoDetailScreen(
        state = TodoUiState(
            todo = current,
            subtasks = subtasks,
            lists = lists,
            allTags = remember(allTodos) { TodoQuery.allTags(allTodos) },
            blockerCandidates = allTodos.filter { !it.done && it.parentSyncId == null && it.syncId !in excluded },
            isNew = route.id == 0L && current.id == 0L,
            habitHeatmap = habitHeatmap,
        ),
        actions = actions,
    )
}
