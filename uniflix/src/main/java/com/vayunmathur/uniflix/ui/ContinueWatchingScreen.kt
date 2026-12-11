package com.vayunmathur.uniflix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.UniflixRepository
import kotlinx.coroutines.flow.map

/** Resume host: collects saved positions for [ContinueWatchingContent]. */
@Composable
fun ContinueWatchingScreen(onBack: (() -> Unit)?, onResume: (ContinueWatchingEntry) -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { UniflixRepository.get(context) }
    val loaded by remember(repository) {
        repository.continueWatching.map { it to true }
    }.collectAsState(initial = emptyList<ContinueWatchingEntry>() to false)
    val (entries, hasLoaded) = loaded
    ContinueWatchingContent(
        entries = entries,
        onBack = onBack,
        onResume = onResume,
        hasLoaded = hasLoaded,
    )
}
