package com.vayunmathur.communicate.ui

import android.content.Context
import androidx.compose.runtime.Composable

/**
 * Release-variant UI seam: the WhatsApp, Signal, and RCS lines do not exist
 * in release, so every state reads as signed-out / unavailable and every
 * action is a no-op — the same results the dev code produces for a disabled
 * line. Nothing here references `:communicate-dev`.
 */
/** WhatsApp is never signed in in release. */
@Composable
internal fun rememberWhatsAppSignedIn(): Boolean = false

/** Account state of one dev-only line, for the accounts screen. */
class LineAccountState(
    val signedIn: Boolean,
    val number: String?,
    val signOut: suspend () -> Unit,
)

/** The RCS MLS native library is never present in release. */
fun isRcsMlsAvailable(): Boolean = false

/** No RCS group focus in release. */
suspend fun hostRcsGroupFocus(groupId: String, subject: String, members: List<String>) = Unit

/** No encrypted RCS chat in release. */
suspend fun startRcsEncryptedChat(context: Context, remoteId: String?, address: String): Boolean =
    false

/** No RCS MLS group in release. */
suspend fun rcsGroupEncrypted(context: Context, convoId: String): Boolean = false

/** Safety numbers are a Signal-only surface; release shows the raw value. */
fun formatSignalSafetyNumber(safetyNumber: String): String = safetyNumber
