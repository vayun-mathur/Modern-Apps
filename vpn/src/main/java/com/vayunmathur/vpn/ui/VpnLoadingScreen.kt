package com.vayunmathur.vpn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.vpn.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Tunnels top app bar,
 * import FAB (when wired), and scaffold pull-to-refresh indicator visible inside
 * the tabbed navigation host while Room emits the initial tunnel snapshot,
 * leaving the content body clean with no empty-state prompt or placeholders.
 */
@Composable
fun VpnLoadingScreen(onImport: (() -> Unit)? = null) {
    val importDesc = stringResource(R.string.open_conf_file)
    LazyListScaffold(
        title = stringResource(R.string.app_name),
        floatingActionButton = {
            if (onImport != null) {
                FloatingActionButton(
                    onClick = onImport,
                    modifier = Modifier.semantics { contentDescription = importDesc },
                ) {
                    IconAdd()
                }
            }
        },
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        isRefreshing = true,
        refreshEnabled = false,
    ) {}
}
