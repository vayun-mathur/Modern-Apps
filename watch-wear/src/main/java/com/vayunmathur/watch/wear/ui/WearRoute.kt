package com.vayunmathur.watch.wear.ui

/** Navigation destinations for the Watch (wear) app; status is the only screen in Stage A. */
sealed interface WearRoute {
    data object Status : WearRoute
}
