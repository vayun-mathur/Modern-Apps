package com.vayunmathur.recorder.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconStop
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.recorder.R

/**
 * Startup loading screen for `Route.Loading`: keeps [RecordingsListScreen]'s real home
 * chrome (search top app bar and record FAB) with the scaffold's pull-to-refresh indicator
 * over a clean empty content area until the initial Room emission arrives.
 */
@Composable
fun RecorderLoadingScreen(
    onToggleRecording: () -> Unit,
    searchQuery: String = "",
    onSearchQueryChange: (String) -> Unit = {},
    isRecording: Boolean = false,
) {
    val fabDescription = stringResource(if (isRecording) R.string.stop_recording else R.string.start_recording)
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
            FloatingActionButton(
                onClick = onToggleRecording,
                modifier = Modifier.semantics { contentDescription = fabDescription },
            ) {
                Box(Modifier.clearAndSetSemantics {}) {
                    if (isRecording) IconStop() else IconMic()
                }
            }
        },
    ) {
        // Empty content area while initial recordings load; scaffold pull-to-refresh shows progress.
    }
}
