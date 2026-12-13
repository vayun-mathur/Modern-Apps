package com.vayunmathur.communicate.data

import androidx.core.net.toUri
import android.content.Context
import android.provider.CallLog
import android.provider.Telephony
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceClient
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceSession
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceThreadCache
import com.vayunmathur.communicate.data.googlevoice.GvCall
import com.vayunmathur.communicate.data.googlevoice.GvCallType
import com.vayunmathur.communicate.data.googlevoice.GvVoicemail
import com.vayunmathur.communicate.data.googlevoice.GvMessage
import com.vayunmathur.communicate.data.googlevoice.GvThread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * CommunicateRepository merged views, cross-line dispatch, delete routing and
 * Google Voice helpers (split from CommunicateRepository.kt for file length).
 *
 * Extension functions on [CommunicateRepository]; behavior identical, call sites unchanged.
 */

/** Toggle a Google Voice thread attribute (read/archive/spam) via batchupdateattributes. */
suspend fun CommunicateRepository.updateGoogleVoiceThread(
    context: Context,
    remoteId: String,
    action: com.vayunmathur.communicate.data.googlevoice.GoogleVoiceParser.ThreadAction,
): Boolean = runCatching {
    GoogleVoiceClient.get(context).updateThreadAttributes(remoteId, action)
    true
}.getOrDefault(false)

/** Reads disk-cached Google Voice threads without network I/O; empty when signed out. */
internal suspend fun CommunicateRepository.loadCachedGoogleVoiceThreads(context: Context): List<SmsThread> {
    val session = GoogleVoiceSession.get(context)
    if (!session.hasUsableCredentials()) return emptyList()
    return GoogleVoiceThreadCache.read(context, session.authUser())
}

/**
 * Fetches live Google Voice threads over HTTP and updates the disk cache.
 * Returns `emptyList()` when signed out, and `null` when the network call fails
 * so callers can preserve previously cached rows.
 */
internal suspend fun CommunicateRepository.fetchLiveGoogleVoiceThreads(
    context: Context,
    resolveContacts: suspend () -> ContactNameLookup = { loadContactNameLookup(context) },
): List<SmsThread>? {
    val session = GoogleVoiceSession.get(context)
    if (!session.hasUsableCredentials()) return emptyList()
    val authUser = session.authUser()
    return try {
        val raw = GoogleVoiceClient.get(context).listThreads()
        val contacts = if (raw.any { it.displayName == null }) resolveContacts() else null
        val mapped = raw.map { it.toSmsThread(context, contacts) }
        GoogleVoiceThreadCache.write(context, authUser, mapped)
        mapped
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }
}

internal suspend fun CommunicateRepository.loadGoogleVoiceThreads(
    context: Context,
    resolveContacts: suspend () -> ContactNameLookup = { loadContactNameLookup(context) },
): List<SmsThread> =
    fetchLiveGoogleVoiceThreads(context, resolveContacts) ?: loadCachedGoogleVoiceThreads(context)

internal suspend fun CommunicateRepository.loadGoogleVoiceCalls(context: Context): List<CommunicateCallLogEntry> {
    val session = GoogleVoiceSession.get(context)
    if (!session.hasUsableCredentials()) return emptyList()
    return runCatching {
        GoogleVoiceClient.get(context).listCalls().map { it.toCallLogEntry(context) }
    }.getOrDefault(emptyList())
}

/** Google Voice voicemails (folder 4) for the Voicemail tab; empty when signed out. */
internal suspend fun CommunicateRepository.loadGoogleVoiceVoicemails(context: Context): List<VoicemailEntry> {
    val session = GoogleVoiceSession.get(context)
    if (!session.hasUsableCredentials()) return emptyList()
    return runCatching {
        val cookie = session.cookieHeader().orEmpty()
        val headers = if (cookie.isNotBlank()) mapOf("Cookie" to cookie) else emptyMap()
        GoogleVoiceClient.get(context).listVoicemails().map { it.toVoicemailEntry(headers) }
    }.getOrDefault(emptyList())
}

/** Voicemail tab contents: carrier rows plus GV rows, newest first. */
suspend fun CommunicateRepository.loadVoicemailsMerged(context: Context): List<VoicemailEntry> =
    withContext(Dispatchers.IO) {
        (loadCarrierVoicemails(context) + loadGoogleVoiceVoicemails(context))
            .sortedByDescending { it.timestampMillis }
    }

/** Mark a voicemail read, routing by line (provider write vs GV batchupdate). */
suspend fun CommunicateRepository.markVoicemailEntryRead(
    context: Context,
    entry: VoicemailEntry,
): Boolean = withContext(Dispatchers.IO) {
    when (entry.line) {
        CommunicateLine.GoogleVoice -> {
            val remoteId = entry.remoteId ?: return@withContext false
            runCatching {
                GoogleVoiceClient.get(context).markVoicemailRead(remoteId)
                true
            }.getOrDefault(false)
        }
        else -> markVoicemailRead(context, entry, read = true)
    }
}

/** Delete/archive a voicemail, routing by line (provider delete vs GV archive). */
suspend fun CommunicateRepository.deleteVoicemailEntry(
    context: Context,
    entry: VoicemailEntry,
): Boolean = withContext(Dispatchers.IO) {
    when (entry.line) {
        CommunicateLine.GoogleVoice -> {
            val remoteId = entry.remoteId ?: return@withContext false
            runCatching {
                GoogleVoiceClient.get(context).updateThreadAttributes(
                    remoteId,
                    com.vayunmathur.communicate.data.googlevoice.GoogleVoiceParser.ThreadAction.Archive,
                )
                true
            }.getOrDefault(false)
        }
        else -> deleteVoicemail(context, entry)
    }
}

// ── Delete ( #542 ) ────────────────────────────────────────────────

/** Delete an entire conversation/thread, routing by [CommunicateLine]. */
suspend fun CommunicateRepository.deleteConversation(
    context: Context,
    thread: SmsThread): Boolean = withContext(Dispatchers.IO) {
    when (thread.line) {
        CommunicateLine.Sim -> deleteSimThread(context, thread.threadId)
        CommunicateLine.GoogleVoice -> thread.remoteId?.let {
            runCatching {
                GoogleVoiceClient.get(context).updateThreadAttributes(
                    it,
                    com.vayunmathur.communicate.data.googlevoice.GoogleVoiceParser.ThreadAction.Archive,
                )
                GoogleVoiceThreadCache.removeThread(context, it)
                true
            }.getOrDefault(false)
        } ?: false
        CommunicateLine.WhatsApp, CommunicateLine.Signal, CommunicateLine.Rcs ->
            deleteLineThread(context, thread.line, thread.remoteId)
    }
}

private fun CommunicateRepository.deleteSimThread(context: Context, threadId: Long): Boolean = runCatching {
    // Provider deletes the thread + its SMS/MMS rows when the conversation is removed.
    val deleted = context.contentResolver.delete(
        "content://mms-sms/conversations/$threadId".toUri(), null, null,
    )
    if (deleted > 0) return true
    // Fallback: delete SMS and MMS rows directly.
    context.contentResolver.delete(
        Telephony.Sms.CONTENT_URI,
        "${Telephony.Sms.THREAD_ID} = ?",
        arrayOf(threadId.toString()))
    context.contentResolver.delete(
        Telephony.Mms.CONTENT_URI,
        "${Telephony.Mms.THREAD_ID} = ?",
        arrayOf(threadId.toString()))
    true
}.getOrDefault(false)

/** Delete a call-log entry, routing by [CommunicateLine]. */
suspend fun CommunicateRepository.deleteCallLog(
    context: Context,
    entry: CommunicateCallLogEntry): Boolean = withContext(Dispatchers.IO) {
    when (entry.line) {
        CommunicateLine.Sim -> runCatching {
            context.contentResolver.delete(
                CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} = ?", arrayOf(entry.id.toString()),
            ) >= 0
        }.getOrDefault(false)
        CommunicateLine.GoogleVoice -> entry.let {
            // GV calls are read-only from the GV API; treat as no-op success locally.
            true
        }
        else -> false
    }
}

/** Whether [line] can send a poll. Only the two in-app protocols have one. */
fun CommunicateRepository.canSendPoll(line: CommunicateLine): Boolean = when (line) {
    CommunicateLine.WhatsApp -> com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled
    CommunicateLine.Signal -> com.vayunmathur.communicate.data.signal.SignalFeature.enabled
    CommunicateLine.Rcs -> com.vayunmathur.communicate.data.rcs.RcsFeature.enabled
    else -> false
}

/**
 * Whether [line] can share a contact. MMS could carry a vCard, but inbound vCard parts are currently
 * discarded, so offering it there would send something the recipient cannot open.
 */
fun CommunicateRepository.canShareContact(line: CommunicateLine): Boolean = when (line) {
    CommunicateLine.WhatsApp -> com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled
    CommunicateLine.Signal -> com.vayunmathur.communicate.data.signal.SignalFeature.enabled
    CommunicateLine.Rcs -> com.vayunmathur.communicate.data.rcs.RcsFeature.enabled
    else -> false
}

/** Send a poll on whichever line owns [conversationId]. */
suspend fun CommunicateRepository.sendPoll(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    question: String,
    options: List<String>,
): Boolean = sendLinePoll(context, line, conversationId, question, options)

/**
 * Vote in a poll. [selectedOptions] are option names, which is what both protocols hash or index.
 *
 * WhatsApp additionally binds a vote to the poll's creator, so [pollCreatorId] and [pollFromMe] are required
 * there; Signal identifies the poll by its message id alone.
 */
suspend fun CommunicateRepository.sendPollVote(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    pollMessageId: String,
    selectedOptions: List<String>,
    pollCreatorId: String? = null,
    pollFromMe: Boolean = false,
): Boolean = sendLinePollVote(context, line, conversationId, pollMessageId, selectedOptions, pollCreatorId, pollFromMe)

/** Share a contact card on whichever line owns the conversation. */
suspend fun CommunicateRepository.shareContact(
    context: Context,
    line: CommunicateLine,
    conversationId: String,
    contact: com.vayunmathur.communicate.ui.SharedContactCard,
): Boolean = shareLineContact(context, line, conversationId, contact)

internal fun GvThread.toSmsThread(
    context: Context,
    contacts: ContactNameLookup? = null,
): SmsThread = SmsThread(
    threadId = CommunicateRepository.stableThreadId(id),
    address = phoneNumber,
    displayName = displayName ?: if (contacts != null) {
        contacts.resolve(phoneNumber)
    } else {
        CommunicateRepository.findContactName(context, phoneNumber)
    },
    snippet =
        snippet.ifBlank { if (messages.any { it.hasMedia }) context.getString(R.string.media_message) else "" },
    timestampMillis = timestampMillis,
    unreadCount = unreadCount,
    line = CommunicateLine.GoogleVoice,
    remoteId = id,
)

internal fun GvMessage.toSmsMessage(threadId: Long, context: Context): SmsMessage = SmsMessage(
    id = ("$threadId#$id").hashCode().toLong(),
    threadId = threadId,
    address = phoneNumber,
    body = text.ifBlank { if (hasMedia) context.getString(R.string.media_message) else "" },
    timestampMillis = timestampMillis,
    outgoing = outgoing,
    read = read,
    line = CommunicateLine.GoogleVoice,
    remoteId = id,
    attachments = mediaUrls.map { CommunicateAttachment(it, "image/*") },
)

internal fun GvCall.toCallLogEntry(context: Context): CommunicateCallLogEntry = CommunicateCallLogEntry(
    id = CommunicateRepository.stableThreadId(id),
    displayName = displayName ?: CommunicateRepository.findContactName(context, phoneNumber),
    phoneNumber = phoneNumber,
    type = type.toCommunicateCallType(),
    timestampMillis = timestampMillis,
    durationSeconds = durationSeconds,
    line = CommunicateLine.GoogleVoice,
)

internal fun GvVoicemail.toVoicemailEntry(audioHeaders: Map<String, String>): VoicemailEntry =
    VoicemailEntry(
        id = CommunicateRepository.stableThreadId(id),
        phoneNumber = phoneNumber,
        timestampMillis = timestampMillis,
        durationSeconds = durationSeconds,
        contentUri = audioUrl.orEmpty(),
        mimeType = "audio/mpeg",
        hasAudio = !audioUrl.isNullOrBlank(),
        transcript = transcript,
        isRead = read,
        subscriptionId = null,
        line = CommunicateLine.GoogleVoice,
        audioHeaders = audioHeaders,
        remoteId = id,
    )

private fun GvCallType.toCommunicateCallType(): CommunicateCallType = when (this) {
    GvCallType.Incoming -> CommunicateCallType.Incoming
    GvCallType.Outgoing -> CommunicateCallType.Outgoing
    GvCallType.Missed -> CommunicateCallType.Missed
    GvCallType.Voicemail -> CommunicateCallType.Voicemail
    GvCallType.Unknown -> CommunicateCallType.Unknown
}
