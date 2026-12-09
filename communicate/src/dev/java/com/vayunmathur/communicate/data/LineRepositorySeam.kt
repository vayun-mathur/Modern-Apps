package com.vayunmathur.communicate.data

import android.content.Context
import com.vayunmathur.communicate.data.signal.SignalClient
import com.vayunmathur.communicate.data.signal.SignalProtocol
import com.vayunmathur.communicate.data.signal.placeCall
import com.vayunmathur.communicate.data.signal.placeGroupCall
import com.vayunmathur.communicate.data.signal.poll
import com.vayunmathur.communicate.data.signal.sendContactCard
import com.vayunmathur.communicate.data.signal.sendMedia
import com.vayunmathur.communicate.data.signal.sendMessage
import com.vayunmathur.communicate.data.signal.sendPollVote
import com.vayunmathur.communicate.data.whatsapp.WhatsAppClient
import com.vayunmathur.communicate.data.whatsapp.deleteChat
import com.vayunmathur.communicate.data.whatsapp.sendContact
import com.vayunmathur.communicate.data.whatsapp.sendMedia
import com.vayunmathur.communicate.data.whatsapp.sendMessage
import com.vayunmathur.communicate.data.whatsapp.sendPoll
import com.vayunmathur.communicate.data.whatsapp.sendPollVote
import com.vayunmathur.communicate.ui.SharedContactCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Dev-variant dispatch for the dev-only lines (WhatsApp / Signal / RCS).
 *
 * Shared repository code routes line-specific work through these functions;
 * the release variant of this file returns the disabled-line results, so
 * release never references `:communicate-dev` classes. Behaviour here is
 * identical to the pre-extraction inline branches.
 */

/** WhatsApp send (text or media + caption), echoing to the local cache. */
internal suspend fun CommunicateRepository.sendWhatsAppMessageViaLine(
    context: Context,
    address: String,
    body: String,
    threadRemoteId: String?,
    attachments: List<CommunicateAttachment>,
): Boolean = runCatching {
    // For WhatsApp the conversation is addressed by JID: use the thread's remoteId when
    // replying to an existing chat, else derive a 1:1 JID from the phone number.
    val jid = threadRemoteId ?: toWhatsAppJid(context, address)
    val sentId = with(WhatsAppClient) {
        if (attachments.isEmpty()) {
            sendMessage(jid, body)
        } else {
            // Attachments are sent here rather than left to a separate call: previously this branch
            // returned success while sending nothing, so picking a photo silently did nothing.
            val mediaOk = sendAttachments(context, attachments) { bytes, mime, name ->
                sendMedia(jid, bytes, mime, name)
            }
            val captionId = if (body.isNotBlank()) sendMessage(jid, body) else ""
            if (mediaOk) captionId else null
        }
    }
    // Echo the outgoing message into the local cache so it shows in our own thread
    // (a primary-only line gets no server echo of its own sends). Cache under the real
    // WA message id so delivery/read receipts can advance its status ticks.
    if (sentId != null && body.isNotBlank()) {
        cacheOutgoingWhatsApp(context, jid, body, sentId.ifBlank { "local-${java.util.UUID.randomUUID()}" })
    }
    sentId != null
}.getOrDefault(false)

/** Signal send (text or media + caption), echoing to the local cache. */
internal suspend fun CommunicateRepository.sendSignalMessageViaLine(
    context: Context,
    address: String,
    body: String,
    threadRemoteId: String?,
    attachments: List<CommunicateAttachment>,
): Boolean {
    val signal = SignalClient.get(context)
    return runCatching {
        val recipient = threadRemoteId ?: toSignalRecipient(context, address)
        val sentId = with(signal) {
            if (attachments.isEmpty()) {
                if (body.isBlank()) null else this@with.sendMessage(recipient, body)
            } else {
                // As with WhatsApp: send the attachments here, rather than reporting success and
                // dropping them.
                val mediaOk = sendAttachments(context, attachments) { bytes, mime, name ->
                    sendMedia(recipient, bytes, mime, name) != null
                }
                val captionId = if (body.isNotBlank()) {
                    this@with.sendMessage(recipient, body)
                } else {
                    ""
                }
                if (mediaOk) captionId else null
            }
        }
        if (sentId != null && body.isNotBlank()) {
            cacheOutgoingSignal(context, recipient, body, sentId.ifBlank { "local-${java.util.UUID.randomUUID()}" })
        }
        sentId != null
    }.getOrDefault(false)
}

/** RCS send with SMS fallback when the contact/transport is not RCS-capable. */
internal suspend fun CommunicateRepository.sendRcsWithSmsFallbackViaLine(
    context: Context,
    address: String,
    body: String,
    threadRemoteId: String?,
    attachments: List<CommunicateAttachment>,
    participants: List<String>,
): Boolean {
    when (sendRcsMessage(context, address, body, threadRemoteId, attachments, participants)) {
        RcsSendResult.Sent -> return true
        RcsSendResult.Failed -> return false
        RcsSendResult.FallbackSms -> {
            // Not RCS-capable or transport unavailable: fall back to SMS on the
            // default subscription and tell the user (never silently downgrade).
            notifyRcsFallback(context)
            val subId = SimManager.activeSims(context).firstOrNull()?.subscriptionId
                ?: SimManager.defaultSmsSubscriptionId()
            val recipients = participants.map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(address) }
            return if (recipients.size > 1 || attachments.isNotEmpty()) {
                sendSimMms(context, subId, recipients, body, attachments)
            } else {
                sendSimSms(context, subId, address, body)
            }
        }
    }
}

/** Place a Signal call (group calls route through the SFU). */
internal suspend fun CommunicateRepository.placeSignalCallForLine(
    context: Context,
    address: String,
    remoteId: String?,
    video: Boolean,
): Boolean = withContext(Dispatchers.IO) {
    // A group call goes to the SFU rather than to a single peer.
    if (remoteId != null && SignalProtocol.isGroupConversation(remoteId)) {
        return@withContext SignalClient.get(context).placeGroupCall(remoteId)
    }
    val target = remoteId?.takeIf { it.isNotBlank() } ?: toSignalRecipient(context, address)
    if (target.isBlank()) {
        false
    } else {
        SignalClient.get(context).placeCall(target, video)
        true
    }
}

/** Delete a WhatsApp / Signal / RCS thread's local + remote state. */
internal suspend fun deleteLineThread(
    context: Context,
    line: CommunicateLine,
    remoteId: String?,
): Boolean = when (line) {
    CommunicateLine.WhatsApp -> remoteId?.let { jid ->
        runCatching {
            val canonicalJid = jid.removePrefix("wa:")
            // Best-effort remote AppState delete / group-leave when connected.
            runCatching { WhatsAppClient.deleteChat(jid, leaveGroup = true) }
            // Delete local DB rows synchronously so delete succeeds even when
            // WhatsAppSyncService is stopped and never races publishSnapshot().
            val db = com.vayunmathur.communicate.data.whatsapp.WhatsAppDatabase.overrideForTest
                ?: WhatsAppClient.db
                ?: com.vayunmathur.communicate.data.whatsapp.WhatsAppDatabase.getDatabase(context)
            db.conversationDao().delete(canonicalJid)
            db.cachedMessageDao().deleteConversation(canonicalJid)
            if (canonicalJid != jid) {
                db.conversationDao().delete(jid)
                db.cachedMessageDao().deleteConversation(jid)
            }
            true
        }.getOrDefault(false)
    } ?: false
    CommunicateLine.Signal -> remoteId?.let { id ->
        runCatching {
            val db = com.vayunmathur.communicate.data.signal.SignalDatabase.getDatabase(context)
            db.conversationDao().delete(id)
            db.cachedMessageDao().deleteConversation(id)
            true
        }.getOrDefault(false)
    } ?: false
    CommunicateLine.Rcs -> remoteId?.let { id ->
        runCatching {
            val db = com.vayunmathur.communicate.data.rcs.RcsDatabase.getDatabase(context)
            db.conversationDao().delete(id)
            db.cachedMessageDao().deleteConversation(id)
            true
        }.getOrDefault(false)
    } ?: false
    else -> false
}

/** Send a poll on a dev-only line (WhatsApp / Signal). */
internal suspend fun sendLinePoll(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    question: String,
    options: List<String>,
): Boolean = when (line) {
    CommunicateLine.WhatsApp -> WhatsAppClient.sendPoll(conversationId, question, options, false) != null
    CommunicateLine.Signal ->
        SignalClient.get(context).poll(conversationId, question, options) != null
    else -> false
}

/** Vote in a dev-only line poll. */
internal suspend fun sendLinePollVote(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    pollMessageId: String,
    selectedOptions: List<String>,
    pollCreatorId: String?,
    pollFromMe: Boolean,
): Boolean = when (line) {
    CommunicateLine.WhatsApp -> WhatsAppClient.sendPollVote(
        conversationId,
        pollMessageId,
        pollCreatorId ?: conversationId,
        pollFromMe,
        selectedOptions,
    )
    CommunicateLine.Signal ->
        SignalClient.get(context).sendPollVote(conversationId, pollMessageId, selectedOptions)
    else -> false
}

/** Share a contact card on a dev-only line. */
internal suspend fun shareLineContact(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    contact: SharedContactCard,
): Boolean = when (line) {
    CommunicateLine.Signal -> SignalClient.get(context).sendContactCard(
        conversationId = conversationId,
        givenName = contact.givenName,
        familyName = contact.familyName,
        phoneNumbers = contact.phoneNumbers,
        emails = contact.emails,
    )
    CommunicateLine.WhatsApp -> {
        // WhatsApp carries a vCard rather than a structured card.
        val display = listOfNotNull(contact.givenName, contact.familyName)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        WhatsAppClient.sendContact(conversationId, display, buildLineVCard(contact))
    }
    else -> false
}

/** Minimal vCard 3.0 — what WhatsApp expects for a shared contact. */
private fun buildLineVCard(contact: SharedContactCard): String {
    val display = listOfNotNull(contact.givenName, contact.familyName)
        .filter { it.isNotBlank() }
        .joinToString(" ")
    return buildString {
        appendLine("BEGIN:VCARD")
        appendLine("VERSION:3.0")
        appendLine("N:${contact.familyName.orEmpty()};${contact.givenName};;;")
        appendLine("FN:$display")
        contact.phoneNumbers.forEach { (number, label) ->
            val type = label?.takeIf { it.isNotBlank() } ?: "CELL"
            appendLine("TEL;TYPE=$type:$number")
        }
        contact.emails.forEach { appendLine("EMAIL:$it") }
        append("END:VCARD")
    }
}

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

/** Parse [serviceData] for [line]; null on other lines or unparseable payloads. */
fun parseLineServiceData(line: CommunicateLine, serviceData: String?): LineServiceDataView? =
    when (line) {
        CommunicateLine.WhatsApp ->
            com.vayunmathur.communicate.data.whatsapp.WhatsAppServiceData.parse(serviceData)?.let { sd ->
                LineServiceDataView(
                    isRevoked = sd.isRevoked,
                    isEdited = sd.isEdited,
                    quotedBody = sd.quotedBody,
                    quotedSender = sd.quotedSender,
                    pollQuestion = sd.pollQuestion,
                    pollOptions = sd.pollOptions.map { LinePollOptionView(it.name, it.voteCount) },
                    senderName = sd.senderName,
                    reactions = sd.reactions.map { LineReactionView(it.emoji, it.count) },
                    mediaMime = sd.mediaMime,
                )
            }
        CommunicateLine.Signal ->
            com.vayunmathur.communicate.data.signal.SignalServiceData.parse(serviceData)?.let { sd ->
                LineServiceDataView(
                    isRevoked = sd.isRevoked,
                    isEdited = sd.isEdited,
                    quotedBody = sd.quotedBody,
                    quotedSender = sd.quotedSender,
                    pollQuestion = sd.pollQuestion,
                    pollOptions = sd.pollOptions.map { LinePollOptionView(it.name, it.voteCount) },
                    senderName = sd.senderName,
                    reactions = sd.reactions.map { LineReactionView(it.emoji, it.count) },
                    mediaMime = sd.mediaMime,
                )
            }
        else -> null
    }

/** True when the WhatsApp thread's disappearing timer is on. */
internal suspend fun whatsAppThreadDisappearing(context: Context, remoteId: String?): Boolean {
    val jid = remoteId?.takeIf { it.isNotBlank() } ?: return false
    return runCatching {
        com.vayunmathur.communicate.data.whatsapp.WhatsAppDatabase.getDatabase(context)
            .conversationDao().getConversation(jid)?.ephemeralExpiration ?: 0L
    }.getOrDefault(0L) > 0L
}
