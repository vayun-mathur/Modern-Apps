package com.vayunmathur.games.hub.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.vayunmathur.games.hub.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Text

/**
 * Startup loading screen for `MainRoute.Loading`: keeps the GameHub top app bar
 * visible inside the tabbed bottom-navigation host with `isRefreshing = true`
 * and a clean empty body (no skeleton placeholders or empty-state prompts)
 * while initial Room and installed-games data loads.
 */
@Composable
fun HubLoadingScreen(modifier: Modifier = Modifier) {
    AppScaffold(
        title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold) },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(modifier.fillMaxSize().padding(padding))
    }
}
