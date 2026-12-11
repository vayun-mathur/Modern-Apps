package com.vayunmathur.launcher.ui

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.wear.ambient.AmbientModeSupport
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.SwipeToDismissBox
import com.vayunmathur.launcher.data.WearLauncherStore
import com.vayunmathur.launcher.domain.resolveWearAppViewMode
import com.vayunmathur.launcher.platform.WearPackageMonitor
import com.vayunmathur.launcher.sync.WearLinkBridge
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.rememberLoadingNavBackStack

/**
 * Watch launcher entry. The first surface is the watch-face home
 * ([WearRoute.Home]: our clock over the selected face's preview art when
 * identifiable), mirroring stock where the face is home; swipe up (or
 * tap) opens the app drawer ([WearRoute.Drawer], stock sysui's
 * AllAppsLauncherActivity equivalent), plus our launcher-owned App view
 * route (stock's equivalent lives in the system Settings app). Back and
 * swipe-to-dismiss pop AppView -> Drawer -> Home one level at a time,
 * finishing only from the root [WearRoute.Home]. It renders from installed
 * apps + the last synced favorites, fully offline.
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
        WearLinkBridge.get(this)
        var activeBackStack: NavBackStack<WearRoute>? = null
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    activeBackStack?.let { handleWearDismiss(it) { finish() } } ?: finish()
                }
            },
        )
        setContent {
            val hasLoaded by store.hasLoaded.collectAsState()
            val backStack = rememberLoadingNavBackStack<WearRoute>(
                loading = WearRoute.Loading,
                ready = hasLoaded,
                target = { WearRoute.Home },
            )
            SideEffect { activeBackStack = backStack }
            MaterialTheme {
                Scaffold {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colors.background),
                    ) {
                        val depth = backStack.backStack.size
                        val route = backStack.last()
                        key(depth, route) {
                            val swipeState = rememberSwipeToDismissBoxState()
                            SwipeToDismissBox(
                                state = swipeState,
                                onDismissed = {
                                    handleWearDismiss(backStack) { finish() }
                                },
                            ) { isBackground ->
                                if (isBackground) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colors.background),
                                    )
                                } else {
                                    when (route) {
                                        WearRoute.Loading -> WearLauncherLoadingScreen()
                                        WearRoute.Home -> WearWatchFaceScreen(
                                            ambient = isAmbient,
                                            ambientTick = ambientTick,
                                            onOpenDrawer = {
                                                pushWearRoute(backStack, WearRoute.Drawer)
                                            },
                                        )
                                        WearRoute.Drawer -> WearLauncherScreen(
                                            store = store,
                                            ambient = isAmbient,
                                            ambientTick = ambientTick,
                                            onOpenAppView = {
                                                pushWearRoute(backStack, WearRoute.AppView)
                                            },
                                        )
                                        WearRoute.AppView -> {
                                            val prefs by store.prefs.collectAsState()
                                            val stockGlobal =
                                                WearPackageMonitor.stockAppViewGlobal(this@WearMainActivity)
                                            val mode = resolveWearAppViewMode(
                                                prefs.appViewOverride(),
                                                stockGlobal,
                                            )
                                            WearAppViewScreen(
                                                mode = mode,
                                                themedIcons = prefs.themedIcons,
                                                onModeChange = { store.setAppViewMode(it) },
                                                onThemedIconsChange = { store.setThemedIcons(it) },
                                                onOpenOnPhone = {
                                                    WearLinkBridge.openOnPhone(this@WearMainActivity)
                                                },
                                            )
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
}

/**
 * Pushes [route] onto [backStack] without duplicating an identical top entry
 * (guards rapid double-taps on drawer/settings triggers).
 */
internal fun pushWearRoute(backStack: NavBackStack<WearRoute>, route: WearRoute) {
    if (backStack.backStack.lastOrNull() == route) return
    backStack.add(route)
}

/**
 * Pops one level when [backStack] has more than one entry; invokes [onFinish]
 * only at the root route.
 */
internal fun handleWearDismiss(backStack: NavBackStack<WearRoute>, onFinish: () -> Unit) {
    if (backStack.backStack.size > 1) {
        backStack.pop()
    } else {
        onFinish()
    }
}
