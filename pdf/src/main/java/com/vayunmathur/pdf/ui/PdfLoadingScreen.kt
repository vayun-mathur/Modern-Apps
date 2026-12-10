package com.vayunmathur.pdf.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.pdf.R

/**
 * Startup loading screen for `Route.Loading`: keeps [InitialScreen]'s real top
 * app bar chrome visible with the scaffold's pull-to-refresh indicator while
 * initial local viewer state hydrates, leaving the content area clean with no
 * skeleton boxes or empty-state prompts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        )
    }
}
