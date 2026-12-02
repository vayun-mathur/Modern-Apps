package com.vayunmathur.communicate.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.communicate.data.rcs.hostGroupFocus
import com.vayunmathur.communicate.data.whatsapp.WhatsAppLineSession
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

/** Account state of one dev-only line, for the accounts screen. */
class LineAccountState(
    val signedIn: Boolean,
    val number: String?,
    val signOut: suspend () -> Unit,
)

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
