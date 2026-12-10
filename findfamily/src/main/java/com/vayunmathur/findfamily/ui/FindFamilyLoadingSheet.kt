package com.vayunmathur.findfamily.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.SheetLoadingContent

/**
 * Startup loading panel for `Route.Loading`: rendered inside [MainPage]'s
 * bottom sheet / side panel via `OverlayPage()` while the live map stays
 * visible and initial Room data loads, avoiding a premature empty state.
 */
@Composable
fun FindFamilyLoadingSheet() {
    SheetLoadingContent()
}
