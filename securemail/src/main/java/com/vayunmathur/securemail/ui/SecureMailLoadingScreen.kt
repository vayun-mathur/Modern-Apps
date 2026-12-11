package com.vayunmathur.securemail.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.securemail.R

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
    val composeLabel = stringResource(R.string.a11y_compose_message)
    AppScaffold(
        topBar = {},
        floatingActionButton = {
            FloatingActionButton(
                onClick = onCompose,
                modifier = Modifier.semantics { contentDescription = composeLabel },
            ) {
                IconAdd(modifier = Modifier.clearAndSetSemantics {})
            }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize())
    }
}
