package com.vayunmathur.todo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.ModalDrawerSheet
import com.vayunmathur.library.ui.ModalNavigationDrawer
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.todo.Route
import com.vayunmathur.todo.data.TodoList
import com.vayunmathur.todo.domain.TodoView
import com.vayunmathur.todo.platform.TodoViewModel

/**
 * Wraps the nav graph with the views panel. At 840dp and wider the panel is permanent, which
 * together with the list-detail layout makes three panes.
 */
@Composable
fun TodoShell(
    shell: TodoShellState,
    viewModel: TodoViewModel,
    backStack: NavBackStack<Route>,
    content: @Composable () -> Unit,
) {
    // The selected view lives in the back stack: the deepest TodoList entry is
    // the list underneath any detail/settings entry pushed on top of it.
    val currentRoute = backStack.backStack.filterIsInstance<Route.TodoList>().lastOrNull()
    val defaultView by viewModel.defaultView.collectAsStateWithLifecycle()
    val view = currentRoute?.let { TodoView.fromKey(it.viewKey) } ?: defaultView ?: TodoView.Today
    val counts by viewModel.counts.collectAsStateWithLifecycle()
    val lists by viewModel.lists.collectAsStateWithLifecycle()
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val lastSync by viewModel.settings.lastSyncAt.collectAsStateWithLifecycle(0L)

    val state = DrawerUiState(view, counts, lists, tags, syncStatus(lastSync))
    val actions = object : DrawerActions {
        override fun select(view: TodoView) {
            viewModel.clearSearchQuery()
            backStack.reset(Route.TodoList(view.key))
            shell.closeDrawer()
        }

        override fun newList() {
            backStack.add(Route.ListEditDialog())
        }

        override fun editList(list: TodoList) {
            backStack.add(Route.ListEditDialog(list.syncId))
        }

        override fun openSettings() {
            backStack.add(Route.Settings)
            shell.closeDrawer()
        }
    }

    val wide = isExpandedWidth()
    SideEffect { shell.permanent = wide }
    if (wide) {
        Row {
            Surface(Modifier.width(PANEL).fillMaxHeight()) { ViewDrawerContent(state, actions) }
            VerticalDivider()
            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
        }
    } else {
        ModalNavigationDrawer(
            drawerState = shell.drawer,
            drawerContent = { ModalDrawerSheet { ViewDrawerContent(state, actions) } },
            content = content,
        )
    }
}

private val PANEL = 280.dp
