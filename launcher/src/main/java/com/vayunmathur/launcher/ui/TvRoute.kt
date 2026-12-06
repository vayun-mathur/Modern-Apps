package com.vayunmathur.launcher.ui

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * The TV nav graph: Home plus its own Settings screen.
 *
 * Named TvRoute (not Route): the phone graph's `Route` lives in this same
 * module, and two same-named sealed interfaces would collide. Same reason
 * for [TvNavigation].
 *
 * The edit menu (move/replace/remove) and the add-app picker are **not**
 * routes: they are overlays inside the home screen, because D-pad focus must
 * stay inside one focus tree while editing. Settings **is** a route: Back
 * from it returns to Home and focus restores to the last app.
 */
@Serializable
sealed interface TvRoute : NavKey {
    /** The banner home: header, Apps rows, Inputs row, More row. */
    @Serializable
    data object Home : TvRoute

    /** The launcher's own TV settings (system settings are an action inside it). */
    @Serializable
    data object Settings : TvRoute
}
