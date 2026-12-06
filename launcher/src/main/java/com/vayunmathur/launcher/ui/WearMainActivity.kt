package com.vayunmathur.launcher.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.wear.ambient.AmbientModeSupport
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.SwipeToDismissBox
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import com.vayunmathur.launcher.data.WearLauncherStore
import com.vayunmathur.library.util.NavBackStack

/**
 * Watch launcher entry. The first surface is the watch-face home
 * ([WearRoute.Home]: our clock over the selected face's preview art when
 * identifiable), mirroring stock where the face is home; swipe up (or
 * tap) opens the app drawer ([WearRoute.Drawer], stock sysui's
 * AllAppsLauncherActivity equivalent), plus our launcher-owned App view
 * route (stock's equivalent lives in the system Settings app). Back
 * pops AppView -> Drawer -> Home, then dismisses; swipe right
 * dismisses from any route, returning to whatever was underneath —
 * the watch face on stock, the previous task here. It
 * renders from installed apps + the last synced favorites, fully offline.
 *
 * Ambient: the activity attaches [AmbientModeSupport] (the public Wear
 * ambient API) and dims/shifts the drawer while the device is ambient.
 * Stock sysui additionally applies low-bit rendering and its own burn-in
 * extras inside the watch-face process; those are privileged and are
 * documented, not faked, in `analysis/wear-launcher-divergences.md`.
 */
class WearMainActivity :
    FragmentActivity(),
    AmbientModeSupport.AmbientCallbackProvider {

    private var ambientController: AmbientModeSupport.AmbientController? = null
    private var isAmbient by mutableStateOf(false)
    private var ambientTick by mutableIntStateOf(0)

    private val ambientCallback = object : AmbientModeSupport.AmbientCallback() {
        override fun onEnterAmbient(ambientDetails: Bundle?) {
            isAmbient = true
        }

        override fun onExitAmbient() {
            isAmbient = false
        }

        override fun onUpdateAmbient() {
            ambientTick += 1
        }
    }

    override fun getAmbientCallback(): AmbientModeSupport.AmbientCallback = ambientCallback

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ambientController = AmbientModeSupport.attach(this)
        // No Bluetooth prompt here: the Watch app owns the conduit link
        // and its permission. With the Watch app absent the bridge stays
        // NotInstalled/Unavailable and the local store keeps working.
        val store = WearLauncherStore.get(this)
        com.vayunmathur.launcher.sync.WearLinkBridge.get(this)
        store.publishWatchState()
        val backStack = NavBackStack<WearRoute>(arrayOf(WearRoute.Home))
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (backStack.last() == WearRoute.Home) finish() else backStack.pop()
            }
        })
        setContent {
            MaterialTheme {
                val route = backStack.last()
                val swipeState = rememberSwipeToDismissBoxState()
                SwipeToDismissBox(
                    state = swipeState,
                    onDismissed = { finish() },
                ) { isBackground ->
                    if (!isBackground) {
                        when (route) {
                            WearRoute.Home -> WearWatchFaceScreen(
                                ambient = isAmbient,
                                ambientTick = ambientTick,
                                onOpenDrawer = { backStack.add(WearRoute.Drawer) },
                            )
                            WearRoute.Drawer -> WearLauncherScreen(
                                store = store,
                                ambient = isAmbient,
                                ambientTick = ambientTick,
                                onOpenAppView = { backStack.add(WearRoute.AppView) },
                            )
                            WearRoute.AppView -> {
                                val prefs by store.prefs.collectAsState()
                                val stockGlobal =
                                    com.vayunmathur.launcher.platform.WearPackageMonitor
                                        .stockAppViewGlobal(this@WearMainActivity)
                                val mode = com.vayunmathur.launcher.domain.resolveWearAppViewMode(
                                    prefs.appViewOverride(),
                                    stockGlobal,
                                )
                                WearAppViewScreen(
                                    mode = mode,
                                    themedIcons = prefs.themedIcons,
                                    onModeChange = { store.setAppViewMode(it) },
                                    onThemedIconsChange = { store.setThemedIcons(it) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

}
