package com.vayunmathur.communicate.ui

import android.content.Context
import androidx.compose.runtime.Composable
import com.vayunmathur.communicate.data.LineChoice

/**
 * Release-variant UI seam: the WhatsApp, Signal, and RCS lines do not exist
 * in release, so every state reads as signed-out / unavailable and every
 * action is a no-op — the same results the dev code produces for a disabled
 * line. Nothing here references `:communicate-dev`.
 */

/** WhatsApp is never signed in in release. */
@Composable
internal fun rememberWhatsAppSignedIn(): Boolean = false

/** Signal is never signed in in release. */
@Composable
internal fun rememberSignalSignedIn(): Boolean = false

/** Account state of one dev-only line, for the accounts screen. */
class LineAccountState(
    val signedIn: Boolean,
    val number: String?,
    val signOut: suspend () -> Unit,
)

/** WhatsApp account state: never registered in release. */
@Composable
internal fun rememberWhatsAppAccount(): LineAccountState = LineAccountState(false, null) {}

/** Signal account state: never registered in release. */
@Composable
internal fun rememberSignalAccount(): LineAccountState = LineAccountState(false, null) {}

/** RCS is unavailable in release (its accounts card is gated off anyway). */
@Composable
internal fun rememberRcsStatusText(): String = "Unavailable"

/** No dev-only line choices in release. */
@Composable
internal fun rememberDevLineChoices(): List<LineChoice> = emptyList()

/** No dev-only sync services in release. */
@Composable
internal fun LineSyncEffects(
    context: Context,
    waSignedIn: Boolean,
    sigSignedIn: Boolean,
) = Unit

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
