package com.vayunmathur.recipes.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.recipes.R

/**
 * Startup placeholder for `Route.Loading`: keeps the real home top bar and shows the
 * scaffold's refresh indicator over an empty content area until initial catalog load settles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipesLoadingScreen() {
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
