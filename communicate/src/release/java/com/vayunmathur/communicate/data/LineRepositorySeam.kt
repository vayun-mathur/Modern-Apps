package com.vayunmathur.communicate.data

import android.content.Context
import com.vayunmathur.communicate.ui.SharedContactCard

/**
 * Release-variant dispatch for the dev-only lines: every entry point
 * returns the disabled-line result, so release never references
 * `:communicate-dev` classes. See the `src/dev` variant for the real
 * dispatch.
 */

/** WhatsApp does not exist in release. */
internal suspend fun CommunicateRepository.sendWhatsAppMessageViaLine(
    context: Context,
    address: String,
    body: String,
    threadRemoteId: String?,
    attachments: List<CommunicateAttachment>,
): Boolean = false

/** Signal does not exist in release. */
internal suspend fun CommunicateRepository.sendSignalMessageViaLine(
    context: Context,
    address: String,
    body: String,
    threadRemoteId: String?,
    attachments: List<CommunicateAttachment>,
): Boolean = false

/** RCS does not exist in release (and never falls back silently). */
internal suspend fun CommunicateRepository.sendRcsWithSmsFallbackViaLine(
    context: Context,
    address: String,
    body: String,
    threadRemoteId: String?,
    attachments: List<CommunicateAttachment>,
    participants: List<String>,
): Boolean = false

/** Signal does not exist in release. */
internal suspend fun CommunicateRepository.placeSignalCallForLine(
    context: Context,
    address: String,
    remoteId: String?,
    video: Boolean,
): Boolean = false

/** No dev-only thread to delete in release. */
internal suspend fun deleteLineThread(
    context: Context,
    line: CommunicateLine,
    remoteId: String?,
): Boolean = false

/** No dev-only poll in release. */
internal suspend fun sendLinePoll(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    question: String,
    options: List<String>,
): Boolean = false

/** No dev-only poll vote in release. */
internal suspend fun sendLinePollVote(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    pollMessageId: String,
    selectedOptions: List<String>,
    pollCreatorId: String?,
    pollFromMe: Boolean,
): Boolean = false

/** No dev-only contact share in release. */
internal suspend fun shareLineContact(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    contact: SharedContactCard,
): Boolean = false

/** Parsed line-specific payload of a unified message, as the UI renders it. */
data class LineServiceDataView(
    val isRevoked: Boolean,
    val isEdited: Boolean,
    val quotedBody: String?,
    val quotedSender: String?,
    val pollQuestion: String?,
    val pollOptions: List<LinePollOptionView>,
    val senderName: String?,
    val reactions: List<LineReactionView>,
    val mediaMime: String?,
)

/** One poll option as rendered in a message bubble. */
data class LinePollOptionView(val name: String, val voteCount: Int)

/** One reaction cluster as rendered in a message bubble. */
data class LineReactionView(val emoji: String, val count: Int)

/** No line service data in release. */
fun parseLineServiceData(line: CommunicateLine, serviceData: String?): LineServiceDataView? = null

/** No WhatsApp disappearing timer in release. */
internal suspend fun whatsAppThreadDisappearing(context: Context, remoteId: String?): Boolean =
    false
