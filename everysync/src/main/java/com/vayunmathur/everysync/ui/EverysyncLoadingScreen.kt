package com.vayunmathur.everysync.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.everysync.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSettings

/**
 * Startup loading screen for `Route.Loading`: keeps the home accounts chrome
 * (top bar, settings action, and add-account FAB) visible with the scaffold's
 * pull-to-refresh indicator while the accounts store emits its first snapshot,
 * leaving the content area clean with no empty state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EverysyncLoadingScreen(
    onOpenSettings: () -> Unit,
    onAddAccount: () -> Unit,
) {
    val addAccountDesc = stringResource(R.string.add_account_title)
    AppScaffold(
        isRefreshing = true,
        refreshEnabled = false,
        title = stringResource(R.string.accounts_title),
        actions = {
            IconButton(onClick = onOpenSettings) {
                IconSettings()
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAddAccount,
                modifier = Modifier.semantics { contentDescription = addAccountDesc },
            ) {
                Box(Modifier.clearAndSetSemantics {}) {
                    IconAdd()
                }
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(padding)) {
            Box(Modifier.fillMaxSize())
        }
    }
}
