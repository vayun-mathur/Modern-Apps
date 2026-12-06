package com.vayunmathur.launcher.ui

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * Watch-launcher routes. Stock sysui has exactly one drawer surface and
 * keeps its App view choice in the system Settings app, so the drawer
 * itself stays a single surface here too: [Drawer] is the stock-identical
 * grid/list, and [AppView] is our launcher-owned equivalent of stock's
 * Settings "App view" preference (ours because the sysui preference is
 * not writable by a third party; the drawer header long-press opens it,
 * where stock's user opens Settings).
 */
@Serializable
sealed interface WearRoute : NavKey {
    @Serializable
    data object Drawer : WearRoute

    @Serializable
    data object AppView : WearRoute
}
