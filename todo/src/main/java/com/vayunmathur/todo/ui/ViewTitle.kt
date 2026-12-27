package com.vayunmathur.todo.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.domain.TodoView

/** Resolves smart-view title string resources for [TodoView]. */
object ViewTitle {
    fun resId(view: TodoView): Int? =
        when (view) {
            TodoView.Inbox -> R.string.view_inbox
            TodoView.Today -> R.string.view_today
            TodoView.Upcoming -> R.string.view_upcoming
            TodoView.Priority -> R.string.view_priority
            TodoView.All -> R.string.view_all
            TodoView.Completed -> R.string.view_completed
            TodoView.Habits -> R.string.view_habits
            TodoView.Grocery -> R.string.view_groceries
            is TodoView.InList, is TodoView.Tagged -> null
        }
}

@Composable
fun viewTitle(
    view: TodoView,
    lists: List<TodoList>,
): String =
    ViewTitle.resId(view)?.let { stringResource(it) } ?: when (view) {
        is TodoView.InList -> {
            val matched = lists.firstOrNull { it.syncId == view.listSyncId }
            matched?.name ?: stringResource(R.string.untitled)
        }
        is TodoView.Tagged -> "#" + view.tag
        else -> ""
    }
