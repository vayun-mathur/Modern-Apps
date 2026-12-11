package com.vayunmathur.vpn.ui.components

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.data.VpnConfig
import com.vayunmathur.vpn.platform.VpnViewModel

/**
 * Remembers a `(VpnConfig) -> Unit` that activates a server through the app's
 * existing tunnel path ([VpnViewModel.startVpn]), running the system VPN
 * consent flow first when needed and retrying the same config after a grant —
 * the same pattern the tunnel list uses.
 *
 * Only the numeric config id (never private key material) is kept in
 * `rememberSaveable` across the system consent dialog.
 */
@Composable
fun rememberServerActivation(vm: VpnViewModel): (VpnConfig) -> Unit {
    val context = LocalContext.current
    val activity = context as? Activity
    val needActivityMsg = stringResource(R.string.need_activity_to_grant_vpn_permission)
    val cannotRequestMsg = stringResource(R.string.cannot_request_vpn_permission)
    var pendingConfigId by rememberSaveable { mutableStateOf<Long?>(null) }
    lateinit var launchPermission: (Intent) -> Unit
    val permissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult(),
        ) { result ->
        val grantedId = pendingConfigId
        pendingConfigId = null
        val granted = grantedId?.let(vm::findConfig)
        if (result.resultCode == Activity.RESULT_OK && granted != null) {
            vm.startVpn(granted, launchPermission)
        } else {
            vm.onVpnPermissionDenied()
        }
    }
    launchPermission = { intent ->
        if (!launchSafely(permissionLauncher, intent, cannotRequestMsg)) {
            pendingConfigId = null
            vm.onVpnPermissionDenied()
        }
    }
    return remember(vm, activity, needActivityMsg, cannotRequestMsg) {
        { config: VpnConfig ->
            if (activity != null) {
                pendingConfigId = config.id
                vm.startVpn(config, launchPermission)
            } else {
                AppMessages.show(needActivityMsg)
            }
        }
    }
}
