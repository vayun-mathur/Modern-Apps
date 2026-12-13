package com.vayunmathur.uniflix.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Startup loading body for [TvRoute.Loading]: leaves the content area clean
 * with no empty-state text or skeleton boxes while `TvAppFrame(isRefreshing = true)`
 * displays the rail and top refresh indicator until Home's local state
 * (continue-watching, watchlist, and cached TMDB rows) has settled.
 */
@Composable
fun UniflixTvLoadingScreen() {
    Box(Modifier.fillMaxSize())
}
