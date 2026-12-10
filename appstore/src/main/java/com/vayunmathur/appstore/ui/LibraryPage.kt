package com.vayunmathur.appstore.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.AppStoreViewModel

/** Binds [AppStoreViewModel] to the stateless [LibraryScreen]. */
@Composable
fun LibraryPage(viewModel: AppStoreViewModel, onAppClick: (UnifiedApp) -> Unit) {
    val state by viewModel.library.collectAsState()
    LibraryScreen(state = state, actions = viewModel, onAppClick = onAppClick)
}

