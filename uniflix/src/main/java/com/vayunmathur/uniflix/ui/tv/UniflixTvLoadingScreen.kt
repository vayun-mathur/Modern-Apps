package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Startup loading body for [TvRoute.Loading]: leaves the content area clean
 * with no empty-state text or skeleton boxes while `TvAppFrame(isRefreshing = true)`
 * displays the rail and top refresh indicator until initial local Room and
 * DataStore state have emitted.
 */
@Composable
fun UniflixTvLoadingScreen() {
    Box(Modifier.fillMaxSize())
}
