package com.vayunmathur.vpn.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.vpn.R
import com.vayunmathur.vpn.Route
import com.vayunmathur.vpn.platform.VpnViewModel
import com.vayunmathur.vpn.ui.components.launchSafely
import com.vayunmathur.vpn.ui.components.openVpnSettings

@Composable
fun ConfigListPage(
    backStack: NavBackStack<Route>,
    vm: VpnViewModel,
) {
    val configs by vm.configs.collectAsStateWithLifecycle()
    val connectingId by vm.connectingId.collectAsStateWithLifecycle()
    val activeId by vm.activeConfigId.collectAsStateWithLifecycle()
    val selectedId = (backStack.last() as? Route.Detail)?.id
    val context = LocalContext.current
    val activity = context as? Activity
    val messenger = rememberMessenger()
    val needActivityMsg = stringResource(R.string.need_activity_to_grant_vpn_permission)
    val cannotOpenPickerMsg = stringResource(R.string.cannot_open_file_picker)
    val cannotRequestPermMsg = stringResource(R.string.cannot_request_vpn_permission)

    // Store only the numeric config id (never private keys) in saved state across
    // the system VPN consent dialog.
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
        if (!launchSafely(permissionLauncher, intent, cannotRequestPermMsg)) {
            pendingConfigId = null
            vm.onVpnPermissionDenied()
        }
    }
    // Open a .conf or .mavpn bundle file via SAF; the ViewModel sniffs which it is.
    val filePicker =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) vm.importFromUri(context, uri)
        }

    ConfigListContent(
        configs = configs,
        connectingId = connectingId,
        activeId = activeId,
        selectedId = selectedId,
        onImport = { launchSafely(filePicker, arrayOf("*/*"), cannotOpenPickerMsg) },
        onGeoPicker = { backStack.add(Route.GeoPicker) },
        onToggleConnect = { cfg ->
            if (activeId == cfg.id) {
                vm.stopVpn()
            } else if (activity != null) {
                pendingConfigId = cfg.id
                vm.startVpn(cfg, launchPermission)
            } else {
                messenger.show(needActivityMsg)
            }
        },
        onOpen = { cfg -> backStack.pushOrReplace(Route.Detail(cfg.id)) },
        onDelete = { cfg ->
            if ((backStack.last() as? Route.Detail)?.id == cfg.id) {
                backStack.pop()
            }
            vm.delete(cfg)
        },
        onBypassList = { backStack.add(Route.BypassList) },
        onAlwaysOnVpn = { openVpnSettings(context) },
    )
}
