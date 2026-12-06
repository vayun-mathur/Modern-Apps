package com.vayunmathur.watch.wear.ui

/** Navigation destinations for the Watch (wear) app. */
sealed interface WearRoute {
    data object Status : WearRoute

    /** Face catalogue: taps open the system picker for the user to confirm the switch. */
    data object Faces : WearRoute
}
