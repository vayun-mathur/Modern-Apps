package com.vayunmathur.things

import android.Manifest
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.IconBluetooth
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.things.platform.DeviceController
import com.vayunmathur.things.platform.DeviceService
import com.vayunmathur.things.platform.HealthConnectHelper

/** Things host activity; initialises device control and gates the UI on permissions. */
class MainActivity : MaActivity() {

    override fun onCreateBeforeContent() {
        val appContext = applicationContext
        // Load persisted pairings off the main thread so Route.Loading resolves straight to the
        // real home state without blocking cold start; the service keeps the link alive in the
        // background and drives auto-connect once remembered devices are known.
        DeviceController.initAsync(appContext) {
            if (DeviceController.hasRememberedDevice()) DeviceService.start(appContext)
        }
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        // The permissions gate sits inside the panel so first-run
        // onboarding is visible in full space too.
        SpatialAppHost {
            // First-run gate: without Bluetooth the app cannot read anything
            // and without Health Connect it has nowhere to put what it reads.
            AppPermissionsGate(
                spec = AppPermissionsSpec(
                    title = stringResource(R.string.permissions_title),
                    subtitle = stringResource(R.string.permissions_rationale),
                    icon = { IconBluetooth() },
                    requirements = bleRequirements() +
                        PermissionRequirement.HealthConnect(
                            permissions = HealthConnectHelper.requiredPermissions,
                            probeGranted = { ctx ->
                                HealthConnectClient.getOrCreate(ctx).permissionController.getGrantedPermissions()
                            },
                            createContract = { PermissionController.createRequestPermissionResultContract() },
                        )
                )
            ) {
                Navigation(
                    onScanClick = { DeviceController.startBottleScan() },
                    onDeviceClick = {
                        DeviceService.start(this@MainActivity)
                        DeviceController.connectBottle(it.address)
                    },
                    onForgetBottle = {
                        DeviceController.disconnectBottle()
                        if (!DeviceController.hasRememberedDevice()) DeviceService.stop(this@MainActivity)
                    },
                    onScaleScanClick = { DeviceController.startScaleScan() },
                    onScaleDeviceClick = {
                        DeviceService.start(this@MainActivity)
                        DeviceController.connectScale(it.address)
                    },
                    onForgetScale = {
                        DeviceController.disconnectScale()
                        if (!DeviceController.hasRememberedDevice()) DeviceService.stop(this@MainActivity)
                    },
                )
            }
        }
    }

    private companion object {
        fun bleRequirements(): List<PermissionRequirement> = buildList {
            add(
                PermissionRequirement.Runtime(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_CONNECT,
                    )
                )
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(PermissionRequirement.notifications())
            }
        }
    }
}
