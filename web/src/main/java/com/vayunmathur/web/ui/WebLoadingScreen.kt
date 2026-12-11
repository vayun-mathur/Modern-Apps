package com.vayunmathur.web.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.web.platform.SearchEngine

/**
 * Startup loading screen for `Route.Loading`: keeps the real browser address/bottom
 * bar chrome visible with controls honestly disabled, shows loading via the scaffold
 * refresh indicator, and leaves the content body clean and empty (no empty-state
 * prompt or skeleton placeholders).
 */
@Composable
fun WebLoadingScreen(
    searchEngine: SearchEngine = SearchEngine.DEFAULT,
    atBottom: Boolean = true,
) {
    BrowserChrome(
        omniboxText = "",
        tabCount = 0,
        tabCountLabel = "",
        searchEngine = searchEngine,
        atBottom = atBottom,
        controlsEnabled = false,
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
