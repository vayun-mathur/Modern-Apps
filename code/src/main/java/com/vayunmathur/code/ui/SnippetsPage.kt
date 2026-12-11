package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.code.Route
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.util.NavBackStack

/**
 * Manager for user-defined snippets: add/edit/delete `(trigger, template, language?)` entries that
 * the ViewModel persists and merges into autocomplete. Templates use `$0` for the caret position.
 * Add/edit is a dialog route ([Route.SnippetEditDialog], -1 = new), never local dialog state.
 */
@Composable
fun SnippetsPage(
    viewModel: EditorViewModel,
    backStack: NavBackStack<Route>,
) {
    AppScaffold(title = stringResource(R.string.user_snippets), backStack = backStack) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            SnippetsContent(
                snippets = viewModel.userSnippets,
                onAdd = { backStack.add(Route.SnippetEditDialog(-1)) },
                onEdit = { backStack.add(Route.SnippetEditDialog(it)) },
                onDelete = { viewModel.deleteSnippet(it) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
