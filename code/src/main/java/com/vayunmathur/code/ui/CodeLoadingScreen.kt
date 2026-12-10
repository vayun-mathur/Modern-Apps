package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.isExpandedWidth

/**
 * Startup loading screen for `Route.Loading`: keeps the editor top app bar chrome
 * (title, drawer menu button on compact widths, quick-open search icon, and settings
 * action) visible with the scaffold's pull-to-refresh indicator while preferences,
 * saved folder, and session tabs load, leaving the content area clean with no empty
 * state.
 */
@Composable
fun CodeLoadingScreen(
    onOpenSettings: () -> Unit = {},
) {
    val expanded = isExpandedWidth()
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
        navigationIcon = {
            if (!expanded) {
                IconButton(onClick = {}, enabled = false) { IconMenu() }
            }
        },
        actions = {
            IconButton(onClick = {}, enabled = false) { IconSearch() }
            IconButton(onClick = onOpenSettings) { IconSettings() }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
