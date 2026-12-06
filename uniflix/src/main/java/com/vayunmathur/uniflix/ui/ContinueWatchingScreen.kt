package com.vayunmathur.uniflix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.UniflixRepository

/** Resume host: collects saved positions for [ContinueWatchingContent]. */
@Composable
fun ContinueWatchingScreen(onBack: (() -> Unit)?, onResume: (ContinueWatchingEntry) -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { UniflixRepository.get(context) }
    val entries by repository.continueWatching.collectAsState(initial = emptyList())
    ContinueWatchingContent(entries = entries, onBack = onBack, onResume = onResume)
}
