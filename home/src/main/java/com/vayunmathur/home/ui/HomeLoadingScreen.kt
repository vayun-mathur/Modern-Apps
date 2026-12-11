package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.home.R
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconBluetooth
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text

/**
 * Startup loading screen for `Route.Loading`: mirrors [HubPickerScreen]'s home
 * chrome (top app bar and setup-hub action) inside [AppScaffold] with
 * `isRefreshing = true` and a clean empty body so no "No Matter hub found"
 * prompt flashes before initial persisted preferences load.
 */
@Composable
fun HomeLoadingScreen(onSetupNewHub: (() -> Unit)? = null) {
    AppScaffold(
        title = stringResource(R.string.app_name),
        isRefreshing = true,
        refreshEnabled = false,
        actions = {
            if (onSetupNewHub != null) {
                OutlinedButton(onClick = onSetupNewHub) {
                    IconBluetooth(modifier = Modifier.clearAndSetSemantics {})
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.picker_setup_hub),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                OutlinedButton(onClick = {}, enabled = false) {
                    IconBluetooth(modifier = Modifier.clearAndSetSemantics {})
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.picker_setup_hub),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
