package com.vayunmathur.todo

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Navigation destinations for the todo app; the back stack is the source of truth for the selected view. */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading destination shown until initial tasks, lists, and default view load. */
    @Serializable
    data object Loading : Route

    /** The task list showing [viewKey] (a `TodoView.key`); the route is the source of truth for the selected view. */
    @Serializable
    data class TodoList(val viewKey: String) : Route

    /** [id] 0 opens a new task, identified across saves by [newSyncId]. */
    @Serializable
    data class TodoDetail(val id: Long, val newSyncId: String? = null) : Route

    /** The app settings screen. */
    @Serializable
    data object Settings : Route

    /** Create ([listSyncId] null) or edit a list dialog. */
    @Serializable
    data class ListEditDialog(val listSyncId: String? = null) : Route

    /** Delete confirmation dialog for the list with [listSyncId]. */
    @Serializable
    data class DeleteListDialog(val listSyncId: String) : Route

    /** Delete confirmation dialog for the task with [todoId]. */
    @Serializable
    data class DeleteTodoDialog(val todoId: Long) : Route

    /** Move dialog (list + section) for the task with [todoId]. */
    @Serializable
    data class MoveTodoDialog(val todoId: Long) : Route

    /** Move dialog for the bulk-selected tasks with [todoIds]. */
    @Serializable
    data class BulkMoveDialog(val todoIds: List<Long>) : Route

    /** Date picker dialog rescheduling the bulk-selected tasks with [todoIds]. */
    @Serializable
    data class BulkDateDialog(val todoIds: List<Long>) : Route

    /** Import confirmation dialog; the parsed tasks are held by the ViewModel. */
    @Serializable
    data object ImportConfirmDialog : Route

    /** Time picker dialog for the daily digest time, starting at [minutes] after midnight. */
    @Serializable
    data class DigestTimeDialog(val minutes: Long) : Route
}
