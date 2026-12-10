package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.LazyListScaffold

/**
 * Startup loading screen for `Route.Loading`: keeps the home Today scaffold
 * (inside the bottom navigation host with Today selected) visible with the
 * scaffold's pull-to-refresh indicator while initial Today, Nutrition, and
 * Body metrics load from Room, leaving the content area clean with no zeroed
 * metrics or empty-state prompts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthLoadingScreen() {
    LazyListScaffold(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
