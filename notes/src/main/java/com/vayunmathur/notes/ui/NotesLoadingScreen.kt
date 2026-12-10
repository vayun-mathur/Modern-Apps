package com.vayunmathur.notes.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconBackup
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRestore
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.R as UiR

/**
 * Startup loading screen for `Route.Loading`: mirrors [NotesListScreen]'s home chrome
 * (search top bar, backup actions, create FAB) with the scaffold's pull-to-refresh
 * indicator and a clean empty content area so no empty state flashes before the notes
 * database emits.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesLoadingScreen(
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    onCreateNote: (() -> Unit)? = null,
    backupButtons: @Composable RowScope.() -> Unit = {
        IconButton(onClick = {}, enabled = false) {
            IconBackup()
        }
        IconButton(onClick = {}, enabled = false) {
            IconRestore()
        }
    },
) {
    LazyListScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        search =
            ScaffoldSearch(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                placeholder = stringResource(UiR.string.search),
            ),
        actions = backupButtons,
        floatingActionButton = {
            if (onCreateNote != null) {
                FloatingActionButton(onClick = onCreateNote) {
                    IconAdd()
                }
            }
        },
    ) {
        // Empty content area while initial notes load; scaffold pull-to-refresh shows progress.
    }
}
