package com.vayunmathur.todo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import com.vayunmathur.todo.domain.TodoView
import com.vayunmathur.todo.platform.TodoViewModel
import com.vayunmathur.todo.ui.IntentEffect
import com.vayunmathur.todo.ui.TodoShell
import com.vayunmathur.todo.ui.registerBulkDialogs
import com.vayunmathur.todo.ui.registerListDialogs
import com.vayunmathur.todo.ui.registerPrimaryEntries
import com.vayunmathur.todo.ui.registerSettingsDialogs
import com.vayunmathur.todo.ui.registerTodoDialogs
import com.vayunmathur.todo.ui.rememberTodoShellState

@Composable
fun Navigation(todoViewModel: TodoViewModel) {
    // Start on Route.Loading until initial tasks, lists, habit logs, and startup
    // settings (including defaultView) have emitted, then resolve in place to the
    // user's default view; later default-view changes do not rewrite the live stack.
    val hasLoaded by todoViewModel.hasLoaded.collectAsStateWithLifecycle()
    val defaultView by todoViewModel.defaultView.collectAsStateWithLifecycle()
    val backStack =
        rememberLoadingNavBackStack<Route>(
            loading = Route.Loading,
            ready = hasLoaded,
            target = { Route.TodoList((defaultView ?: TodoView.Today).key) },
        )
    val shell = rememberTodoShellState()
    IntentEffect(backStack, todoViewModel)
    TodoShell(shell, todoViewModel, backStack) {
        MainNavigation(backStack) {
            registerPrimaryEntries(backStack, todoViewModel, shell, defaultView)
            registerListDialogs(backStack, todoViewModel, shell)
            registerTodoDialogs(backStack, todoViewModel)
            registerBulkDialogs(backStack, todoViewModel)
            registerSettingsDialogs(backStack, todoViewModel)
        }
    }
}
