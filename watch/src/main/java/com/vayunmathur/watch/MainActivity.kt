package com.vayunmathur.watch

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.watch.data.WatchPrefs
import com.vayunmathur.watch.platform.WatchRageshakeNotifier
import com.vayunmathur.watch.service.ConduitService
import com.vayunmathur.watch.service.MediaSessionBridge
import com.vayunmathur.watch.service.WatchFacesBridge
import com.vayunmathur.watch.service.shouldStartConduitOnResume
import kotlinx.coroutines.launch

/**
 * Entry activity: gates on all required permissions via [AppPermissionsGate],
 * starts the conduit service once watch setup is complete, and renders
 * [Navigation] (first launch opens the watch setup screen before any RFCOMM
 * dial begins).
 */
class MainActivity : MaActivity() {
    override fun onCreateBeforeContent() {
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        lifecycleScope.launch {
            if (WatchPrefs.isSetupCompleteAwait(this@MainActivity)) {
                ConduitService.start(this@MainActivity)
                MediaSessionBridge.start(this@MainActivity)
                WatchFacesBridge.start(this@MainActivity)
            }
        }
        handleWatchRageshakeIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWatchRageshakeIntent(intent)
    }

    private fun handleWatchRageshakeIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(WatchRageshakeNotifier.EXTRA_OPEN_RAGESHAKE, false) == true) {
            intent.removeExtra(WatchRageshakeNotifier.EXTRA_OPEN_RAGESHAKE)
            deferAfterFirstFrame { requestRageshake() }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            if (!WatchPrefs.isSetupCompleteAwait(this@MainActivity)) return@launch
            if (
                shouldStartConduitOnResume(
                    WearLinkPermissions.isGranted(this@MainActivity),
                    ConduitRuntime.state.value.linkState,
                )
            ) {
                ConduitService.start(this@MainActivity)
            }
            MediaSessionBridge.start(this@MainActivity)
            WatchFacesBridge.start(this@MainActivity)
        }
    }

    @Composable
    override fun Content() {
        val requirements =
            remember {
                buildList {
                    add(PermissionRequirement.Runtime(arrayOf(Manifest.permission.BLUETOOTH_CONNECT)))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        add(PermissionRequirement.Runtime(arrayOf(Manifest.permission.POST_NOTIFICATIONS)))
                        add(PermissionRequirement.Runtime(arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)))
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                        add(PermissionRequirement.Runtime(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK)))
                    }
                    add(PermissionRequirement.NotificationListener)
                    add(PermissionRequirement.Overlay)
                }
            }
        AppPermissionsGate(
            spec =
                AppPermissionsSpec(
                    title = stringResource(R.string.app_name),
                    requirements = requirements,
                ),
        ) {
            Navigation()
        }
    }
}
