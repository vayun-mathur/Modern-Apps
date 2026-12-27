package com.vayunmathur.books.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.books.R
import com.vayunmathur.library.ui.AppScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps the Books top bar visible with the
 * scaffold refresh indicator while Room and DataStore state load, omitting any empty-state prompt.
 */
@Composable
fun BooksLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        )
    }
}
