package com.vayunmathur.maps.ui

/** Watch navigation destinations: the rendered map home only. */
sealed interface WearRoute {
    /** The rendered map (home, and the only watch screen). */
    data object Map : WearRoute
}
