package com.vayunmathur.communicate.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.communicate.data.LineChoice
import com.vayunmathur.communicate.data.rcs.RcsFeature
import com.vayunmathur.communicate.data.rcs.RcsRegistrationState
import com.vayunmathur.communicate.data.rcs.RcsSipTransport
import com.vayunmathur.communicate.data.rcs.hostGroupFocus
import com.vayunmathur.communicate.data.signal.SignalLineSession
import com.vayunmathur.communicate.data.whatsapp.WhatsAppLineSession
import com.vayunmathur.communicate.telephony.RcsSyncService
import com.vayunmathur.communicate.telephony.SignalSyncService
import com.vayunmathur.communicate.telephony.WhatsAppSyncService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Dev-variant UI seam for the dev-only lines (WhatsApp / Signal / RCS).
 *
 * Shared screens read line state and trigger line actions through these
 * functions; the release variant returns the disabled-line results, so
 * release never references `:communicate-dev` classes.
 */

/** WhatsApp signed-in state for the host navigation/effects. */
@Composable
internal fun rememberWhatsAppSignedIn(): Boolean {
    val context = LocalContext.current
    val session = remember { WhatsAppLineSession.get(context) }
    val signedIn by session.signedInFlow.collectAsState(initial = false)
    return signedIn
}

/** Signal signed-in state for the host navigation/effects. */
@Composable
internal fun rememberSignalSignedIn(): Boolean {
    val context = LocalContext.current
    val session = remember { SignalLineSession.get(context) }
    val signedIn by session.signedInFlow.collectAsState(initial = false)
    return signedIn
}

/** Account state of one dev-only line, for the accounts screen. */
class LineAccountState(
    val signedIn: Boolean,
    val number: String?,
    val signOut: suspend () -> Unit,
)

/** WhatsApp account state (signed-in, number, sign-out action). */
@Composable
internal fun rememberWhatsAppAccount(): LineAccountState {
    val context = LocalContext.current
    val session = remember { WhatsAppLineSession.get(context) }
    val signedIn by session.signedInFlow.collectAsState(initial = false)
    val number by session.phoneNumberFlow.collectAsState(initial = null)
    return LineAccountState(signedIn, number) { session.signOut(context) }
}

/** Signal account state (signed-in, number, sign-out action). */
@Composable
internal fun rememberSignalAccount(): LineAccountState {
    val context = LocalContext.current
    val session = remember { SignalLineSession.get(context) }
    val signedIn by session.signedInFlow.collectAsState(initial = false)
    val number by session.phoneNumberFlow.collectAsState(initial = null)
    return LineAccountState(signedIn, number) { session.signOut(context) }
}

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

/** Owns the dev-only lines' foreground sync services. */
@Composable
internal fun LineSyncEffects(
    context: Context,
    waSignedIn: Boolean,
    sigSignedIn: Boolean,
) {
    // Own the WhatsApp always-on receive state via its foreground sync service (dev-only).
    LaunchedEffect(waSignedIn) {
        if (!com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled) return@LaunchedEffect
        if (waSignedIn) WhatsAppSyncService.start(context) else WhatsAppSyncService.stop(context)
    }

    // Own the Signal always-on receive state via its foreground sync service (dev-only).
    LaunchedEffect(sigSignedIn) {
        if (!com.vayunmathur.communicate.data.signal.SignalFeature.enabled) return@LaunchedEffect
        if (sigSignedIn) SignalSyncService.start(context) else SignalSyncService.stop(context)
    }

    // Own the RCS always-on receive state via its foreground sync service (dev-only).
    // Provisioning IS the session: Available owns the service, anything else stops it.
    val rcsState by RcsSipTransport.state.collectAsState(initial = RcsRegistrationState.Unknown)
    LaunchedEffect(rcsState) {
        if (!RcsFeature.enabled) return@LaunchedEffect
        if (rcsState is RcsRegistrationState.Available) RcsSyncService.start(context)
        else RcsSyncService.stop(context)
    }
}

/** True when the RCS MLS native library is present. */
fun isRcsMlsAvailable(): Boolean =
    com.vayunmathur.communicate.data.rcs.e2e.RustMlsCrypto.isAvailable

/** Host an unencrypted RCS group focus for [members]. */
suspend fun hostRcsGroupFocus(groupId: String, subject: String, members: List<String>) {
    com.vayunmathur.communicate.data.rcs.RcsSessionManager.hostGroupFocus(groupId, subject, members)
}

/** Start (or join) an encrypted 1:1 RCS chat with the thread peer. */
suspend fun startRcsEncryptedChat(context: Context, remoteId: String?, address: String): Boolean =
    withContext(Dispatchers.IO) {
        val local = com.vayunmathur.communicate.data.rcs.e2e.RcsE2E.localE164(context)
            ?: return@withContext false
        val peer = remoteId?.takeIf { it.isNotBlank() } ?: address
        // Fast path: cached key package → create group immediately.
        val cached = com.vayunmathur.communicate.data.rcs.e2e.RcsPeerKeys.consume(peer)
        if (cached != null) {
            com.vayunmathur.communicate.data.rcs.e2e.RcsE2E.setupGroupWithPeer(
                context, local, peer, peer, cached,
            )
        } else {
            com.vayunmathur.communicate.data.rcs.e2e.RcsE2E.requestEncryptedChat(
                context, local, peer,
            )
        }
    }

/** True when [convoId] has an RCS MLS group (encrypted). */
suspend fun rcsGroupEncrypted(context: Context, convoId: String): Boolean =
    com.vayunmathur.communicate.data.rcs.e2e.RcsE2E.groupIdFor(context, convoId) != null

/** Format a Signal safety number for display. */
fun formatSignalSafetyNumber(safetyNumber: String): String =
    com.vayunmathur.communicate.data.signal.SignalSafetyNumber.format(safetyNumber)
