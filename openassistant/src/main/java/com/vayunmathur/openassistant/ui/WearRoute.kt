package com.vayunmathur.openassistant.ui

/** Watch navigation destinations. Screen changes only ever happen through these routes. */
sealed interface WearRoute {
    /** The single voice-query screen: mic in, spoken answer out. */
    data object Voice : WearRoute
}
