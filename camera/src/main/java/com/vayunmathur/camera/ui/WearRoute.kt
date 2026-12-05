package com.vayunmathur.camera.ui

/** Watch navigation destinations. Screen changes only ever happen through these routes. */
sealed interface WearRoute {
    /** Single "Open in phone" button, shown while the phone Camera app is not open. */
    data object OpenOnPhone : WearRoute

    /** Live viewfinder with the one mode-themed capture button (phone Camera app open). */
    data object Viewfinder : WearRoute
}
