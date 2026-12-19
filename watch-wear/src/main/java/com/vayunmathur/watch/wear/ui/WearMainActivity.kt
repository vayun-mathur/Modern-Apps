package com.vayunmathur.watch.wear.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.SwipeToDismissBox
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import com.vayunmathur.library.wearlink.WearBackStack
import com.vayunmathur.library.wearlink.WearLinkPermissions
import com.vayunmathur.library.wearlink.WearPermissionRequirement
import com.vayunmathur.library.wearlink.WearPermissionsGate
import com.vayunmathur.library.wearlink.conduit.ConduitRuntime
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.intents.WatchWearEntryIntents
import com.vayunmathur.watch.wear.platform.MediaControlsNotifier
import com.vayunmathur.watch.wear.service.ConduitService
import com.vayunmathur.watch.wear.service.MediaControlsBridge
import com.vayunmathur.watch.wear.service.WatchFacesBridge
import com.vayunmathur.watch.wear.service.shouldStartConduitOnResume

/** Initial permissions required by the Watch conduit app on Wear OS. */
internal fun watchWearPermissions(): List<WearPermissionRequirement> =
    listOf(
        WearPermissionRequirement.bluetooth(),
        WearPermissionRequirement.notifications(),
    )

/** Watch entry: gates on required permissions, starts the conduit service, then shows link status or the face list. */
class WearMainActivity : ComponentActivity() {
    private var requestedRoute by mutableStateOf<WearRoute>(WearRoute.Status)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConduitService.start(this)
        WatchFacesBridge.start(this)
        requestedRoute = WatchWearEntryIntents.parseMainLaunch(intent)
        val requirements = watchWearPermissions()
        setContent {
            MaterialTheme {
                Scaffold(
                    timeText = { TimeText() },
                    vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
                        WearPermissionsGate(
                            requirements = requirements,
                            showTimeText = false,
                            onAllGranted = {
                                ConduitService.start(this@WearMainActivity)
                                WatchFacesBridge.start(this@WearMainActivity)
                                MediaControlsNotifier.update(this@WearMainActivity, MediaControlsBridge.state.value)
                            },
                        ) {
                            val targetRoute = requestedRoute
                            val conduitLoaded by ConduitService.hasLoaded.collectAsState()
                            val facesLoaded by WatchFacesBridge.hasLoaded.collectAsState()
                            val hasLoaded = if (targetRoute == WearRoute.Faces) facesLoaded else conduitLoaded
                            var backStack by rememberSaveable(stateSaver = wearBackStackSaver(targetRoute)) {
                                mutableStateOf(
                                    WearBackStack(if (hasLoaded) targetRoute else WearRoute.Loading),
                                )
                            }
                            var navRevision by remember { mutableIntStateOf(0) }
                            LaunchedEffect(hasLoaded, targetRoute) {
                                if (hasLoaded && backStack.current == WearRoute.Loading) {
                                    backStack = WearBackStack(targetRoute)
                                    navRevision++
                                } else if (targetRoute == WearRoute.Faces && backStack.current == WearRoute.Status) {
                                    backStack.navigate(WearRoute.Faces)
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
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedRoute = WatchWearEntryIntents.parseMainLaunch(intent)
    }

    override fun onResume() {
        super.onResume()
        WatchFacesBridge.start(this)
        if (shouldStartConduitOnResume(WearLinkPermissions.isGranted(this), ConduitRuntime.state.value.linkState)) {
            ConduitService.start(this)
        }
    }

    /** Launch extras and back-stack state saver for [WearMainActivity]. */
    companion object {
        /** Open the face list instead of status (picker fallback trampoline). */
        const val EXTRA_SHOW_FACES = "showFaces"

        private fun wearBackStackSaver(fallback: WearRoute) =
            listSaver<WearBackStack<WearRoute>, String>(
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
