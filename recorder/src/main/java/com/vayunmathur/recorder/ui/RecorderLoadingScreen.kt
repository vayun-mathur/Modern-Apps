package com.vayunmathur.recorder.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.FabPosition
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.recorder.R
import com.vayunmathur.recorder.ui.components.RecordButton

/**
 * Startup loading screen for `Route.Loading`: keeps [RecordingsListScreen]'s real home
 * chrome (search top app bar and centered round red record button) with the scaffold's
 * pull-to-refresh indicator over a clean empty content area until the initial Room
 * emission arrives.
 */
@Composable
fun RecorderLoadingScreen(
    onStartRecording: () -> Unit,
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
) {
    LazyListScaffold(
        title = stringResource(R.string.app_name),
        search =
            ScaffoldSearch(
                query = searchQuery,
                onQueryChange = onSearchQueryChange,
                placeholder = stringResource(R.string.search),
            ),
        isRefreshing = true,
        refreshEnabled = false,
        floatingActionButton = {
            RecordButton(
                isRecording = false,
                onClick = onStartRecording,
            )
        },
        floatingActionButtonPosition = FabPosition.Center,
    ) {
        // Empty content area while initial recordings load; scaffold pull-to-refresh shows progress.
    }
}
