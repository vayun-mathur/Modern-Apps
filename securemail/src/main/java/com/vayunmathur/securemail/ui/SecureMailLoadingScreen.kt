package com.vayunmathur.securemail.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd

/**
 * Startup loading screen for `Route.Loading`: mirrors the Inbox home chrome
 * (no app bar, compose FAB, inside the host's bottom navigation bar with Inbox
 * selected) with the scaffold refresh indicator while account, lock, and
 * initial inbox state hydrate, leaving the body empty with no "No mail yet."
 * or onboarding prompt.
 */
@Composable
fun SecureMailLoadingScreen(
    onCompose: () -> Unit,
) {
    AppScaffold(
        topBar = {},
        floatingActionButton = {
            FloatingActionButton(onClick = onCompose) { IconAdd() }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize())
    }
}
