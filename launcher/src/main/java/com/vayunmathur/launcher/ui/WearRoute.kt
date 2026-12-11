package com.vayunmathur.launcher.ui

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * Watch-launcher routes. The first surface is [Home]: a watch-face screen
 * (our clock over the selected face's declared preview art when that face
 * can be identified; see `WearWatchFaceScreen`), mirroring stock where
 * the watch face is home and the app drawer is one swipe away. [Drawer]
 * is the stock-identical grid/list, one swipe up (or tap) from [Home];
 * [AppView] is our launcher-owned equivalent of stock's Settings "App
 * view" preference (ours because the sysui preference is not writable by
 * a third party; the drawer header long-press opens it, where stock's
 * user opens Settings).
 */
@Serializable
sealed interface WearRoute : NavKey {
    /** Startup placeholder shown while local watch launcher preferences and favorites hydrate. */
    @Serializable
    data object Loading : WearRoute

    /** Watch-face home surface. */
    @Serializable
    data object Home : WearRoute

    /** Watch app drawer surface (grid or list). */
    @Serializable
    data object Drawer : WearRoute

    /** Launcher-owned App view and themed-icon preferences surface. */
    @Serializable
    data object AppView : WearRoute
}
