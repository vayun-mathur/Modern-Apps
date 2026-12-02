package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.communicate.data.LineChoice
import com.vayunmathur.communicate.data.rcs.RcsFeature
import com.vayunmathur.communicate.data.rcs.RcsRegistrationState
import com.vayunmathur.communicate.data.rcs.RcsSipTransport
import com.vayunmathur.communicate.data.signal.SignalLineSession
import com.vayunmathur.communicate.data.whatsapp.WhatsAppLineSession

/** Dev-only line choices (WhatsApp / Signal / RCS) for the line picker. */
@Composable
internal fun rememberDevLineChoices(): List<LineChoice> {
    val context = LocalContext.current
    val waSession = remember { WhatsAppLineSession.get(context) }
    val wa by waSession.signedInFlow.collectAsState(initial = false)
    val sigSession = remember { SignalLineSession.get(context) }
    val sig by sigSession.signedInFlow.collectAsState(initial = false)
    // WhatsApp/Signal are dev-only features (unofficial primary clients) — never offer in release.
    // RCS is dev-only too (single-registration platform APIs).
    val waEnabled = wa && com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled
    val sigEnabled = sig && com.vayunmathur.communicate.data.signal.SignalFeature.enabled
    val rcsState by RcsSipTransport.state.collectAsState(
        initial = RcsRegistrationState.Unknown,
    )
    val rcsEnabled = RcsFeature.enabled &&
        rcsState is RcsRegistrationState.Available
    return (if (waEnabled) listOf(LineChoice.WhatsApp) else emptyList()) +
        (if (sigEnabled) listOf(LineChoice.Signal) else emptyList()) +
        (if (rcsEnabled) listOf(LineChoice.Rcs) else emptyList())
}
