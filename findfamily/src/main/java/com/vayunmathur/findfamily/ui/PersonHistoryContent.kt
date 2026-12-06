package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.findfamily.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api

/**
 * Stateless history screen: a full-screen map with the history scrubber
 * floating at its bottom, inside an [AppScaffold] whose back button pops
 * to the live map page. The map and scrubber are slots so the store
 * listing preview can render the page without the tile renderer or the
 * location-history flow. No history FAB is hosted here — this is the
 * history screen itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonHistoryContent(
    userName: String,
    onBack: () -> Unit,
    map: @Composable () -> Unit,
    scrubber: @Composable BoxScope.() -> Unit,
) {
    AppScaffold(
        title = stringResource(R.string.history_title, userName),
        onNavigateBack = onBack,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            map()
            scrubber()
        }
    }
}
