package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.communicate.data.rcs.RcsRegistrationState
import com.vayunmathur.communicate.data.rcs.RcsSipTransport

/** Human-readable RCS registration state for the accounts screen. */
@Composable
internal fun rememberRcsStatusText(): String {
    val state by RcsSipTransport.state.collectAsState(initial = RcsRegistrationState.Unknown)
    return when (val s = state) {
        is RcsRegistrationState.Available -> "Available"
        is RcsRegistrationState.Provisioning -> "Checking…"
        is RcsRegistrationState.Disabled -> "Disabled"
        is RcsRegistrationState.Unknown -> "Not checked"
        is RcsRegistrationState.Unavailable -> "Unavailable: ${s.reason}"
    }
}
