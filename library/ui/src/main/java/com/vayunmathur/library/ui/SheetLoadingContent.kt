package com.vayunmathur.library.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * Centered Material 3 loading indicator for sheet/panel `Route.Loading`
 * overlays that sit inside a persistent host (such as a live map's bottom
 * sheet) without their own [AppScaffold] pull-to-refresh box.
 *
 * Full screens hosted in an `AppScaffold` family member should pass
 * `isRefreshing = true, refreshEnabled = false` on the scaffold instead.
 */
@Composable
fun SheetLoadingContent(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xxl),
        contentAlignment = Alignment.Center,
    ) {
        LoadingIndicator()
    }
}
