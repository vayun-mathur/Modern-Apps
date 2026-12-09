package com.vayunmathur.securemail.platform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.securemail.Route

/** Holds a pending deep-link/share route until Navigation consumes it (after unlock). */
object IntentState {
    var navigationRoute by mutableStateOf<Route?>(null)
}
