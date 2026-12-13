package com.vayunmathur.communicate.data

import android.content.Context

/**
 * Release-variant no-op counterparts of the dev-only line repository
 * extensions (the real implementations live in `src/dev`, over
 * `:communicate-dev`). The WhatsApp, Signal, and RCS lines do not exist in
 * release, so every entry point degrades to the same result the dev code
 * returns when its line is disabled or signed out. MEX/presence helpers
 * whose return types are dev-line types have no release counterpart:
 * nothing in shared code calls them.
 */

/** Result of an RCS send attempt, so the caller can fall back to SMS. */
enum class RcsSendResult {
    Sent,
    FallbackSms,
    Failed,
}

// ---- RCS ----

internal suspend fun CommunicateRepository.loadRcsThreads(
    context: Context,
    resolveContacts: suspend () -> ContactNameLookup = { ContactNameLookup.EMPTY },
): List<SmsThread> = emptyList()

internal suspend fun CommunicateRepository.loadRcsMessages(
    context: Context,
    conversationId: String,
): List<SmsMessage> = emptyList()

suspend fun CommunicateRepository.sendRcsMessage(
    context: Context,
    address: String,
    body: String,
    threadRemoteId: String? = null,
    attachments: List<CommunicateAttachment> = emptyList(),
    participants: List<String> = emptyList(),
    fromOutbox: Boolean = false,
): RcsSendResult = RcsSendResult.Failed

internal fun CommunicateRepository.toRcsRecipient(context: Context, address: String): String = address

internal suspend fun CommunicateRepository.cacheOutgoingRcs(
    context: Context,
    conversationId: String,
    body: String,
    messageId: String,
) = Unit

internal suspend fun CommunicateRepository.cacheInboundRcs(
    context: Context,
    conversationId: String,
    body: String,
    senderId: String = "",
    messageId: String = "",
    ftUrl: String? = null,
    ftMime: String? = null,
) = Unit

internal suspend fun CommunicateRepository.cacheOutgoingRcsFile(
    context: Context,
    conversationId: String,
    body: String,
    messageId: String,
    ftUrl: String?,
    ftMime: String?,
) = Unit

suspend fun CommunicateRepository.markRcsRead(
    context: Context,
    remoteId: String?,
    address: String,
) = Unit

fun CommunicateRepository.notifyRcsFallback(context: Context) = Unit

suspend fun CommunicateRepository.sendRcsGeopush(
    context: Context,
    recipient: String,
    latitude: Double,
    longitude: Double,
    label: String? = null,
): Boolean = false

suspend fun CommunicateRepository.revokeRcsMessage(
    context: Context,
    conversationId: String,
    messageId: String,
): Boolean = false

suspend fun CommunicateRepository.editRcsMessage(
    context: Context,
    conversationId: String,
    messageId: String,
    newText: String,
): Boolean = false

internal suspend fun CommunicateRepository.hasRcsE2eGroup(
    context: Context,
    recipient: String,
): Boolean = false

internal suspend fun CommunicateRepository.encryptForE2E(
    context: Context,
    recipient: String,
    body: String,
): ByteArray? = null

suspend fun CommunicateRepository.createEncryptedRcsGroup(
    context: Context,
    conversationId: String,
    members: List<String>,
): Boolean = false

// ---- Signal ----

internal suspend fun CommunicateRepository.loadSignalThreads(
    context: Context,
    resolveContacts: suspend () -> ContactNameLookup = { ContactNameLookup.EMPTY },
): List<SmsThread> = emptyList()

internal suspend fun CommunicateRepository.loadSignalMessages(
    context: Context,
    conversationId: String,
): List<SmsMessage> = emptyList()

suspend fun CommunicateRepository.sendSignalReaction(
    conversationId: String,
    messageId: String,
    emoji: String,
): Boolean = false

suspend fun CommunicateRepository.editSignalMessage(
    conversationId: String,
    messageId: String,
    newBody: String,
): Boolean = false

suspend fun CommunicateRepository.revokeSignalMessage(
    conversationId: String,
    messageId: String,
): Boolean = false

suspend fun CommunicateRepository.sendSignalPoll(
    conversationId: String,
    question: String,
    options: List<String>,
): String? = null

suspend fun CommunicateRepository.sendSignalPollVote(
    conversationId: String,
    pollMessageId: String,
    selectedOptions: List<String>,
): Boolean = false

suspend fun CommunicateRepository.sendSignalMedia(
    conversationId: String,
    bytes: ByteArray,
    mimeType: String,
): String? = null

suspend fun CommunicateRepository.sendSignalReadReceipt(
    conversationId: String,
    lastMessageId: String?,
    lastTimestamp: Long,
): Boolean = false

suspend fun CommunicateRepository.markSignalRead(
    context: Context,
    remoteId: String?,
    address: String,
    alreadyReadId: String?,
): String? = null

suspend fun CommunicateRepository.signalPendingIdentityChange(
    context: Context,
    remoteId: String?,
    address: String,
): Pair<String, String>? = null

suspend fun CommunicateRepository.acceptSignalIdentity(
    context: Context,
    remoteId: String?,
    address: String,
    keyHex: String,
): Boolean = false

suspend fun CommunicateRepository.createSignalGroup(
    context: Context,
    subject: String,
    contacts: List<String>,
): String? = null

fun CommunicateRepository.isSignalConnected(): Boolean = false

internal fun CommunicateRepository.toSignalRecipient(context: Context, address: String): String =
    address

internal suspend fun CommunicateRepository.cacheOutgoingSignal(
    context: Context,
    conversationId: String,
    body: String,
    messageId: String,
) = Unit

// ---- WhatsApp ----

internal suspend fun CommunicateRepository.loadWhatsAppThreads(
    context: Context,
    resolveContacts: suspend () -> ContactNameLookup = { ContactNameLookup.EMPTY },
): List<SmsThread> = emptyList()

internal fun CommunicateRepository.parseParticipantsCsv(stored: String?): List<String> =
    emptyList()

internal suspend fun CommunicateRepository.loadWhatsAppMessages(
    context: Context,
    jid: String,
): List<SmsMessage> = emptyList()

suspend fun CommunicateRepository.sendWhatsAppReaction(
    jid: String,
    messageId: String,
    emoji: String,
    targetFromMe: Boolean,
    targetSenderJid: String?,
): Boolean = false

suspend fun CommunicateRepository.editWhatsAppMessage(
    jid: String,
    messageId: String,
    newBody: String,
): Boolean = false

suspend fun CommunicateRepository.revokeWhatsAppMessage(
    jid: String,
    messageId: String,
    senderJid: String = "",
): Boolean = false

suspend fun CommunicateRepository.sendWhatsAppPollVote(
    jid: String,
    pollMessageId: String,
    pollCreatorJid: String,
    pollFromMe: Boolean,
    selectedOptionNames: List<String>,
): Boolean = false

suspend fun CommunicateRepository.createWhatsAppPoll(
    jid: String,
    question: String,
    options: List<String>,
    selectableCount: Int = 0,
): String? = null

internal suspend fun CommunicateRepository.sendAttachments(
    context: Context,
    attachments: List<CommunicateAttachment>,
    send: suspend (ByteArray, String, String?) -> Boolean,
): Boolean = false

suspend fun CommunicateRepository.sendWhatsAppMedia(
    jid: String,
    bytes: ByteArray,
    mimeType: String,
    fileName: String?,
): Boolean = false

fun CommunicateRepository.isWhatsAppConnected(): Boolean = false

suspend fun CommunicateRepository.whatsAppRefreshPresence(conversationId: String) = Unit

suspend fun CommunicateRepository.sendWhatsAppReadReceipt(
    jid: String,
    lastMessageId: String?,
    lastTimestamp: Long,
    senderJid: String? = null,
): Boolean = false

suspend fun CommunicateRepository.markWhatsAppRead(
    context: Context,
    remoteId: String?,
    address: String,
    alreadyReadId: String?,
): String? = null

internal fun CommunicateRepository.toWhatsAppJid(context: Context, address: String): String =
    address

internal suspend fun CommunicateRepository.cacheOutgoingWhatsApp(
    context: Context,
    jid: String,
    body: String,
    messageId: String,
) = Unit

fun CommunicateRepository.whatsAppPlaceCall(conversationId: String, video: Boolean = false) = Unit

fun CommunicateRepository.whatsAppAnswerCall() = Unit

fun CommunicateRepository.whatsAppRejectCall() = Unit

fun CommunicateRepository.whatsAppHangupCall() = Unit

fun CommunicateRepository.whatsAppSetCallMuted(muted: Boolean) = Unit

fun CommunicateRepository.whatsAppSetCallSpeaker(on: Boolean) = Unit

suspend fun CommunicateRepository.createWhatsAppGroup(
    context: Context,
    subject: String,
    contacts: List<String>,
): String? = null
