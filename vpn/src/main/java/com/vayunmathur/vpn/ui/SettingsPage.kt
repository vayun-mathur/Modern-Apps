package com.vayunmathur.vpn.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.SettingsPage as SharedSettingsPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.ui.components.openVpnSettings

@Composable
fun SettingsPage(backStack: NavBackStack<Route>) {
    val context = LocalContext.current
    SharedSettingsPage(
        title = stringResource(UiR.string.settings),
    ) {
        Action(
            title = stringResource(R.string.always_on_vpn),
            onClick = { openVpnSettings(context) },
        )
        Action(
            title = stringResource(R.string.bypass_list),
            onClick = { backStack.add(Route.BypassList) },
        )
    }
}
