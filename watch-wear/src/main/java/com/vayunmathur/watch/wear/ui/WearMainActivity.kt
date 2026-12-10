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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.SwipeToDismissBox
import com.vayunmathur.library.wearlink.WearBackStack
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.platform.MediaControlsNotifier
import com.vayunmathur.watch.wear.service.ConduitService
import com.vayunmathur.watch.wear.service.MediaControlsBridge
import com.vayunmathur.watch.wear.service.WatchFacesBridge
import com.vayunmathur.watch.wear.service.shouldStartConduitOnResume

/** Watch entry: starts the conduit service, then shows link status or the face list. */
class WearMainActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (WearLinkPermissions.isGranted(this)) {
                ConduitService.start(this)
            }
            if (results[Manifest.permission.POST_NOTIFICATIONS] == true) {
                MediaControlsNotifier.update(this, MediaControlsBridge.state.value)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestMissingPermissions()
        ConduitService.start(this)
        WatchFacesBridge.start(this)
        val targetRoute = if (intent.getBooleanExtra(EXTRA_SHOW_FACES, false)) {
            WearRoute.Faces
        } else {
            WearRoute.Status
        }
        setContent {
            MaterialTheme {
                Scaffold {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
                        val conduitLoaded by ConduitService.hasLoaded.collectAsState()
                        val facesLoaded by WatchFacesBridge.hasLoaded.collectAsState()
                        val hasLoaded = if (targetRoute == WearRoute.Faces) facesLoaded else conduitLoaded
                        var backStack by rememberSaveable(stateSaver = wearBackStackSaver(targetRoute)) {
                            mutableStateOf(
                                WearBackStack(if (hasLoaded) targetRoute else WearRoute.Loading),
                            )
                        }
                        var navRevision by remember { mutableIntStateOf(0) }
                        LaunchedEffect(hasLoaded) {
                            if (hasLoaded && backStack.current == WearRoute.Loading) {
                                backStack = WearBackStack(targetRoute)
                                navRevision++
                            }
                        }
                        // Read navRevision so Compose recomposes on back-stack mutations.
                        val currentRoute = remember(navRevision, backStack) { backStack.current }
                        val canPop = remember(navRevision, backStack) { backStack.depth > 1 }
                        BackHandler(enabled = canPop) {
                            if (backStack.pop()) navRevision++
                        }
                        key(navRevision, currentRoute) {
                            SwipeToDismissBox(
                                onDismissed = {
                                    if (backStack.pop()) {
                                        navRevision++
                                    } else {
                                        finish()
                                    }
                                },
                                hasBackground = canPop,
                            ) { isBackground ->
                                if (isBackground) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .fillMaxSize()
                                                .background(MaterialTheme.colors.background),
                                    )
                                } else {
                                    when (currentRoute) {
                                        WearRoute.Loading ->
                                            WatchWearLoadingContent(
                                                titleRes =
                                                    if (targetRoute == WearRoute.Faces) {
                                                        R.string.watch_faces
                                                    } else {
                                                        R.string.app_name
                                                    },
                                            )
                                        WearRoute.Status ->
                                            WatchWearStatusScreen(
                                                onOpenFaces = {
                                                    backStack.navigate(WearRoute.Faces)
                                                    navRevision++
                                                },
                                                onRequestBluetoothPermission = { requestMissingPermissions() },
                                            )
                                        WearRoute.Faces -> WatchFacesScreen()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (shouldStartConduitOnResume(WearLinkPermissions.isGranted(this), ConduitRuntime.state.value.linkState)) {
            ConduitService.start(this)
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

        private fun wearBackStackSaver(fallback: WearRoute) = listSaver<WearBackStack<WearRoute>, String>(
            save = { stack -> stack.entries.map { it.key } },
            restore = { keys ->
                val routes = keys.map { WearRoute.fromKey(it) }
                WearBackStack(routes.firstOrNull() ?: fallback).apply {
                    routes.drop(1).forEach { navigate(it) }
                }
            },
        )
    }
}
