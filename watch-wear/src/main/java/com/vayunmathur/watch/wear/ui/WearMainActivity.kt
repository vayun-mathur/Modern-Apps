package com.vayunmathur.watch.wear.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.watch.wear.service.ConduitService
import com.vayunmathur.watch.wear.service.WatchFacesBridge

/** Watch entry: starts the conduit service, then shows link status or the face list. */
class WearMainActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (WearLinkPermissions.isGranted(this)) {
                ConduitService.start(this)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestMissingPermissions()
        ConduitService.start(this)
        WatchFacesBridge.start(this)
        val startOnFaces = intent.getBooleanExtra(EXTRA_SHOW_FACES, false)
        setContent {
            MaterialTheme {
                Scaffold {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
                        var route: WearRoute by remember {
                            mutableStateOf(if (startOnFaces) WearRoute.Faces else WearRoute.Status)
                        }
                        BackHandler(enabled = route != WearRoute.Status && !startOnFaces) {
                            route = WearRoute.Status
                        }
                        when (route) {
                            WearRoute.Status -> WatchWearStatusScreen(
                                onOpenFaces = { route = WearRoute.Faces },
                                onRequestBluetoothPermission = { requestMissingPermissions() },
                            )
                            WearRoute.Faces -> WatchFacesScreen()
                        }
                    }
                }
            }
        }
    }

    private fun requestMissingPermissions() {
        val missing = buildList {
            if (!WearLinkPermissions.isGranted(this@WearMainActivity)) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    this@WearMainActivity,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    companion object {
        /** Open the face list instead of status (picker fallback trampoline). */
        const val EXTRA_SHOW_FACES = "showFaces"
    }
}
