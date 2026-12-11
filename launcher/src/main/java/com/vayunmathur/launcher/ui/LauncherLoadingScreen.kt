package com.vayunmathur.launcher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.vayunmathur.library.ui.AppScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps `containerColor = Color.Transparent`
 * so the live wallpaper behind `MainNavigation` stays visible, shows loading via the
 * scaffold's refresh indicator, and leaves the workspace area clean and empty.
 */
@Composable
fun LauncherLoadingScreen() {
    AppScaffold(
        topBar = {},
        containerColor = Color.Transparent,
        isRefreshing = true,
        refreshEnabled = false,
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        )
    }
}
