package com.vayunmathur.things.ui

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
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconWidgets
import com.vayunmathur.things.R

/**
 * Startup loading screen for `Route.Loading`: keeps the Home top app bar,
 * disabled devices action, and scaffold refresh indicator visible while
 * persisted device pairings load, omitting the "No devices added" empty state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThingsLoadingScreen() {
    val addDeviceLabel = stringResource(R.string.add_device)
    AppScaffold(
        title = stringResource(R.string.app_name),
        actions = {
            IconButton(
                onClick = {},
                enabled = false,
                modifier = Modifier.semantics { contentDescription = addDeviceLabel },
            ) {
                IconWidgets(modifier = Modifier.clearAndSetSemantics {})
            }
        },
        isRefreshing = true,
        refreshEnabled = false,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Box(Modifier.fillMaxSize())
        }
    }
}
