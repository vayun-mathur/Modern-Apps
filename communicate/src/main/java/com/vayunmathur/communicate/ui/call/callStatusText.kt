package com.vayunmathur.communicate.ui.call

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallState

@Composable
internal fun callStatusText(state: InAppCallState): String {
    val lineName = when (state.line) {
        CommunicateLine.Signal -> stringResource(R.string.account_signal)
        CommunicateLine.WhatsApp -> stringResource(R.string.account_whatsapp)
        CommunicateLine.GoogleVoice -> stringResource(R.string.account_google_voice)
        CommunicateLine.Sim -> stringResource(R.string.account_sim)
        CommunicateLine.Rcs -> stringResource(R.string.account_rcs)
        else -> ""
    }
    return when (state.phase) {
        InAppCallPhase.Outgoing -> stringResource(R.string.call_state_dialing)
        InAppCallPhase.Incoming -> if (lineName.isBlank()) {
            stringResource(R.string.call_state_incoming_generic)
        } else {
            "${stringResource(R.string.call_state_incoming_generic)} - $lineName"
        }
        InAppCallPhase.Connecting -> stringResource(R.string.call_state_connecting)
        // Once connected the duration carries the status, so name the line instead — unless held.
        InAppCallPhase.Active -> if (state.held) {
            stringResource(R.string.call_state_on_hold)
        } else {
            lineName
        }
        InAppCallPhase.Ended -> state.endReason?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.call_state_ended)
        InAppCallPhase.Idle -> ""
    }
}
