package com.vayunmathur.remote.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRefresh
import com.vayunmathur.remote.R

/** Startup loading placeholder keeping real top-bar chrome over a clean empty body. */
@Composable
fun RemoteLoadingScreen() {
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(onClick = {}, enabled = false) {
                IconRefresh()
            }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
