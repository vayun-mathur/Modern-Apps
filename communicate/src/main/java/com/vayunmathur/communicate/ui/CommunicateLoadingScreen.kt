package com.vayunmathur.communicate.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconPerson

/**
 * Startup loading destination (`Route.Loading`) for `:communicate`.
 *
 * Keeps the Messages tab chrome (top app bar, Accounts action, compose FAB —
 * hosted inside `TabbedPagerScaffold` with the bottom nav bar visible) while
 * initial conversations load, using the scaffold's top refresh indicator with
 * no premature empty state.
 */
@Composable
fun CommunicateLoadingScreen(
    onOpenAccounts: () -> Unit = {},
    onNewMessage: () -> Unit = {},
) {
    AppScaffold(
        title = stringResource(R.string.messages_title),
        isRefreshing = true,
        refreshEnabled = false,
        actions = {
            IconButton(onClick = onOpenAccounts) { IconPerson() }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onNewMessage) { IconAdd() }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize())
    }
}
