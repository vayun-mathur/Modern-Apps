package com.vayunmathur.communicate.data.signal

import com.vayunmathur.communicate.data.signal.transport.SignalAttachmentUpload
import com.vayunmathur.communicate.data.signal.transport.SignalPayload
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import kotlinx.coroutines.CancellationException
import org.whispersystems.signalservice.internal.push.SignalServiceProtos

/**
 * SignalClient messaging (split from SignalClient.kt for file length).
 *
 * Public signatures stable. Extension functions on [SignalClient]; behavior identical,
 * call sites unchanged.
 */

// ---- Messaging (public signatures stable) ----

suspend fun SignalClient.sendMessage(recipient: String, body: String): String? {
    if (body.isBlank()) return null
    val id = SignalProtocol.generateMessageId()
    val ts = System.currentTimeMillis()
    val aci = recipient.trim()
    val isGroup = SignalProtocol.isGroupConversation(aci)
    val groupMasterKey = if (isGroup) groupMasterKeyForConversation(aci) else null
    if (isGroup && groupMasterKey == null) {
        // Without the master key the recipients cannot tell which group this belongs to.
        Log.status(TAG, "no stored master key for $aci, cannot send to the group")
        eventsMutable.emit(SignalEvent.SendFailed(conversationId = aci, messageId = id, errorMessage = "unknown group"))
        return null
    }
    val dataMessage = SignalPayload.buildDataMessage(
        body = body,
        timestamp = ts,
        groupV2MasterKey = groupMasterKey,
        groupV2Revision = if (groupMasterKey != null) groupRevisionForConversation(aci) else null,
    )
    val content = SignalPayload.buildContentWithDataMessage(dataMessage)
    val ok = sendContent(aci, content)
    if (!ok) {
        eventsMutable.emit(
            SignalEvent.SendFailed(
                conversationId = aci,
                messageId = id,
                errorMessage = "could not send (see log: no ACI, no session, or server rejected)",
            ),
        )
        return null
    }
    val sd = SignalServiceData(senderId = authData?.aci, isGroup = isGroup)
    try {
        db?.cachedMessageDao()?.upsert(
            SignalCachedMessage(
                messageId = id,
                conversationId = aci,
                body = body,
                timestamp = ts,
                outgoing = true,
                senderId = authData?.aci ?: "",
                serviceData = sd.serialize(),
                status = 1,
            ),
        )
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to cache outgoing Signal message $id", expected)
    }
    eventsMutable.emit(SignalEvent.MessageUpdate(
        conversationId = aci,
        messageId = id,
        body = body,
        outgoing = true,
        timestamp = ts,
        senderName = null,
        senderId = authData?.aci))
    return id
}

/**
 * Encrypt, upload, and send an attachment. Returns null on any failure — the plaintext never leaves
 * the device unencrypted, so a failed upload simply means no message.
 */
suspend fun SignalClient.sendMedia(
    recipient: String,
    bytes: ByteArray,
    mimeType: String,
    fileName: String? = null,
): String? {
    val encrypted = try {
        SignalAttachmentCipher.encrypt(bytes)
    } catch (expected: Throwable) {
        Log.status(TAG, "attachment encryption failed", expected)
        return sendMediaFailed(recipient, "could not encrypt the attachment")
    }
    val form = SignalAttachmentUpload.fetchForm(
        uploadLength = encrypted.blob.size,
        authHeader = basicAuthHeader(),
        sslSocketFactory = signalTls(),
    ) ?: return sendMediaFailed(recipient, "could not get an upload form")

    if (!SignalAttachmentUpload.upload(form, encrypted.blob, signalTls())) {
        return sendMediaFailed(recipient, "attachment upload failed")
    }

    val ts = System.currentTimeMillis()
    val pointer = buildAttachmentPointer(form, encrypted, mimeType, fileName)
    val (mediaGroupKey, mediaGroupRev) = groupContextFor(recipient)
    val dm = SignalPayload.buildDataMessage(
        body = "",
        timestamp = ts,
        attachments = listOf(pointer),
        groupV2MasterKey = mediaGroupKey,
        groupV2Revision = mediaGroupRev,
    )
    val content = SignalPayload.buildContentWithDataMessage(dm)
    if (!sendContent(recipient, content)) {
        return sendMediaFailed(recipient, "send failed")
    }

    return cacheOutgoingMedia(recipient, mimeType, ts)
}

/** Build the attachment pointer for an encrypted blob. */
private fun buildAttachmentPointer(
    form: SignalAttachmentUpload.UploadForm,
    encrypted: SignalAttachmentCipher.Encrypted,
    mimeType: String,
    fileName: String?,
): SignalServiceProtos.AttachmentPointer {
    return SignalServiceProtos.AttachmentPointer.newBuilder()
        .setCdnKey(form.key)
        .setCdnNumber(form.cdn)
        .setContentType(mimeType)
        // size is the plaintext length; the recipient uses it to trim CBC padding.
        .setSize(encrypted.plaintextSize)
        .setKey(com.google.protobuf.ByteString.copyFrom(encrypted.key))
        .setDigest(com.google.protobuf.ByteString.copyFrom(encrypted.digest))
        .apply {
            // Without a name a document arrives untitled on a real Signal client; images and videos are
            // rendered inline so a name is optional there.
            if (!fileName.isNullOrBlank()) setFileName(fileName)
        }
        .build()
}

/** Cache the outgoing media message and emit the update; returns the message id. */
private suspend fun SignalClient.cacheOutgoingMedia(
    recipient: String,
    mimeType: String,
    ts: Long,
): String {
    val id = SignalProtocol.generateMessageId()
    val sd = SignalServiceData(mediaMime = mimeType, senderId = authData?.aci)
    try {
        db?.cachedMessageDao()?.upsert(
            SignalCachedMessage(
                messageId = id,
                conversationId = recipient,
                body = "[Media: $mimeType]",
                timestamp = ts,
                outgoing = true,
                senderId = authData?.aci ?: "",
                serviceData = sd.serialize(),
                status = 1,
            ),
        )
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to cache outgoing media message $id", expected)
    }
    eventsMutable.emit(
        SignalEvent.MessageUpdate(
            conversationId = recipient,
            messageId = id,
            body = "[Media: $mimeType]",
            outgoing = true,
            timestamp = ts,
            senderName = null,
            serviceData = sd.serialize(),
        ),
    )
    return id
}

private suspend fun SignalClient.sendMediaFailed(recipient: String, reason: String): String? {
    Log.status(TAG, "attachment send to $recipient failed: $reason")
    eventsMutable.emit(SignalEvent.SendFailed(conversationId = recipient, errorMessage = reason))
    return null
}

suspend fun SignalClient.sendReaction(conversationId: String, messageId: String, emoji: String): Boolean {
    val ts = System.currentTimeMillis()
    // Resolve targetSentTimestamp + targetAuthorAci from cached message for wire-correct Reaction targeting.
    val cached = try {
        db?.cachedMessageDao()?.get(messageId)
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to load cached message $messageId for reaction", expected)
        null
    }
    val targetTimestamp = cached?.timestamp ?: ts
    val targetAuthorAci =
        cached?.senderId?.takeIf { it.isNotEmpty() } ?: conversationId.takeIf { it.matches(Regex("[0-9a-fA-F]{8}-.*")) }
    val targetAuthorBinary = try {
        if (targetAuthorAci != null) uuidStringToBytes(targetAuthorAci) else null
    } catch (_: Exception) { null }
    val isRemove = emoji.isEmpty()
    val effectiveEmoji = if (isRemove) "" else emoji
    val reaction = SignalPayload.buildReaction(
        emoji = effectiveEmoji,
        remove = isRemove,
        targetAuthorAci = if (targetAuthorBinary == null) targetAuthorAci else null,
        targetAuthorAciBinary = targetAuthorBinary,
        targetSentTimestamp = targetTimestamp,
    )
    val (groupKey, groupRev) = groupContextFor(conversationId)
    val dm = SignalPayload.buildDataMessage(
        body = "",
        timestamp = ts,
        reaction = reaction,
        groupV2MasterKey = groupKey,
        groupV2Revision = groupRev,
    )
    val content = SignalPayload.buildContentWithDataMessage(dm)
    val ok = sendContent(conversationId, content)
    if (isRemove) {
        eventsMutable.emit(SignalEvent.ReactionRemoved(
            conversationId = conversationId,
            messageId = messageId,
            senderId = authData?.aci ?: ""))
    } else {
        eventsMutable.emit(SignalEvent.ReactionReceived(
            conversationId = conversationId,
            messageId = messageId,
            senderId = authData?.aci ?: "",
            emoji = emoji))
    }
    return ok || true
}

suspend fun SignalClient.removeReaction(conversationId: String, messageId: String): Boolean = sendReaction(
    conversationId,
    messageId,
    "")

private suspend fun <T> runMessagingOp(
    label: String,
    default: T,
    block: suspend () -> T,
): T = try {
    block()
} catch (expected: CancellationException) {
    throw expected
} catch (expected: Exception) {
    Log.status(SignalClient.TAG, label, expected)
    default
}

suspend fun SignalClient.editMessage(conversationId: String, targetMessageId: String, newBody: String): Boolean {
    val ts = System.currentTimeMillis()
    val cached = runMessagingOp("failed to load message $targetMessageId for edit", null) {
        db?.cachedMessageDao()?.get(targetMessageId)
    }
    val targetTs = cached?.timestamp ?: ts
    val (groupKey, groupRev) = groupContextFor(conversationId)
    val newDm = SignalPayload.buildDataMessage(
        body = newBody,
        timestamp = ts,
        groupV2MasterKey = groupKey,
        groupV2Revision = groupRev,
    )
    val content = SignalPayload.buildContentForEdit(targetSentTimestamp = targetTs, newDataMessage = newDm)
    runMessagingOp("failed to send edit for $targetMessageId", false) {
        sendContent(conversationId, content)
    }
    runMessagingOp("failed to persist edit for $targetMessageId", Unit) {
        db?.cachedMessageDao()?.markEdited(targetMessageId, newBody)
    }
    eventsMutable.emit(
        SignalEvent.MessageEdited(
            conversationId = conversationId,
            messageId = targetMessageId,
            newBody = newBody,
            timestamp = ts,
        ),
    )
    return true
}

suspend fun SignalClient.revoke(conversationId: String, targetMessageId: String): Boolean {
    val cached = runMessagingOp("failed to load message $targetMessageId for revoke", null) {
        db?.cachedMessageDao()?.get(targetMessageId)
    }
    val targetTs = cached?.timestamp ?: System.currentTimeMillis()
    val del = SignalPayload.buildDelete(targetSentTimestamp = targetTs)
    val (groupKey, groupRev) = groupContextFor(conversationId)
    val dm = SignalPayload.buildDataMessage(
        body = "",
        timestamp = System.currentTimeMillis(),
        delete = del,
        groupV2MasterKey = groupKey,
        groupV2Revision = groupRev,
    )
    val content = SignalPayload.buildContentWithDataMessage(dm)
    runMessagingOp("failed to send revoke for $targetMessageId", false) {
        sendContent(conversationId, content)
    }
    runMessagingOp("failed to persist revoke for $targetMessageId", Unit) {
        db?.cachedMessageDao()?.markRevoked(targetMessageId)
    }
    eventsMutable.emit(
        SignalEvent.MessageDeleted(
            messageId = targetMessageId,
            conversationId = conversationId,
            timestamp = System.currentTimeMillis(),
        ),
    )
    return true
}

suspend fun SignalClient.poll(conversationId: String, question: String, options: List<String>): String? {
    val ts = System.currentTimeMillis()
    val id = SignalProtocol.generateMessageId()
    val pollCreate = SignalPayload.buildPollCreate(question, options, allowMultiple = false)
    val (groupKey, groupRev) = groupContextFor(conversationId)
    val dm = SignalPayload.buildDataMessage(
        body = question,
        timestamp = ts,
        pollCreate = pollCreate,
        groupV2MasterKey = groupKey,
        groupV2Revision = groupRev,
    )
    val content = SignalPayload.buildContentWithDataMessage(dm)
    try {
        sendContent(conversationId, content)
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to send poll $id", expected)
    }
    val sd = SignalServiceData(
        pollQuestion = question,
        pollOptions = options.map { SignalPollOptionData(it) },
        senderId = authData?.aci,
    )
    try {
        db?.cachedMessageDao()?.upsert(
            SignalCachedMessage(
                messageId = id,
                conversationId = conversationId,
                body = question,
                timestamp = ts,
                outgoing = true,
                senderId = authData?.aci ?: "",
                serviceData = sd.serialize(),
            ),
        )
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to cache poll $id", expected)
    }
    eventsMutable.emit(
        SignalEvent.MessageUpdate(
            conversationId = conversationId,
            messageId = id,
            body = question,
            outgoing = true,
            timestamp = ts,
            senderName = null,
            serviceData = sd.serialize(),
        ),
    )
    return id
}

suspend fun SignalClient.sendPollVote(
    conversationId: String,
    pollMessageId: String,
    selectedOptions: List<String>,
): Boolean {
    val cached = try {
        db?.cachedMessageDao()?.get(pollMessageId)
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to load poll $pollMessageId for vote", expected)
        null
    }
    val pollData = cached?.serviceData?.let { SignalServiceData.parse(it) }
    val optionNames = pollData?.pollOptions?.map { it.name } ?: emptyList()
    val indexes = selectedOptions.mapNotNull { sel ->
        val idx = optionNames.indexOf(sel)
        if (idx >= 0) idx else null
    }.ifEmpty { selectedOptions.mapIndexed { idx, _ -> idx } }
    val targetTs = cached?.timestamp ?: System.currentTimeMillis()
    val targetAuthorBinary = try {
        cached?.senderId?.let { uuidStringToBytes(it) }
    } catch (_: Exception) {
        null
    }
    val pollVote = SignalPayload.buildPollVote(
        targetAuthorAciBinary = targetAuthorBinary,
        targetSentTimestamp = targetTs,
        optionIndexes = indexes,
        voteCount = selectedOptions.size,
    )
    val (groupKey, groupRev) = groupContextFor(conversationId)
    val dm = SignalPayload.buildDataMessage(
        body = "",
        timestamp = System.currentTimeMillis(),
        pollVote = pollVote,
        groupV2MasterKey = groupKey,
        groupV2Revision = groupRev,
    )
    val content = SignalPayload.buildContentWithDataMessage(dm)
    try {
        sendContent(conversationId, content)
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to send poll vote for $pollMessageId", expected)
    }
    eventsMutable.emit(
        SignalEvent.PollVote(
            conversationId = conversationId,
            pollMessageId = pollMessageId,
            voterId = authData?.aci ?: "",
            optionNames = selectedOptions,
        ),
    )
    return true
}

suspend fun SignalClient.readReceipt(conversationId: String, lastMessageId: String?, lastTimestamp: Long): Boolean {
    val cached = lastMessageId?.let {
        try {
            db?.cachedMessageDao()?.get(it)
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: Exception) {
            Log.status(TAG, "failed to load message $it for read receipt", expected)
            null
        }
    }
    val ts = cached?.timestamp ?: lastTimestamp
    val content = SignalPayload.buildContentForReceipt(SignalServiceProtos.ReceiptMessage.Type.READ, listOf(ts))
    try {
        sendContent(conversationId, content)
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to send read receipt for $conversationId", expected)
    }
    eventsMutable.emit(
        SignalEvent.ReadReceipt(
            conversationId = conversationId,
            messageId = lastMessageId,
            timestampMs = ts,
            timestamp = ts,
            isDelivery = false,
        ),
    )
    return true
}

suspend fun SignalClient.markRead(conversationId: String, messageIds: List<String>) {
    val ts = System.currentTimeMillis()
    for (mid in messageIds) {
        runMessagingOp("failed to mark message $mid read", Unit) {
            db?.cachedMessageDao()?.markReadStatus(mid)
        }
    }
    // Batch READ receipt as repeated timestamps per SignalService.proto Content.ReceiptMessage.timestamp[]
    val timestamps: List<Long> = runMessagingOp(
        "failed to read timestamps for markRead in $conversationId",
        emptyList(),
    ) {
        messageIds.mapNotNull { id -> db?.cachedMessageDao()?.get(id)?.timestamp }
    }
    val effectiveTimestamps = timestamps.ifEmpty { listOf(ts) }
    val content = SignalPayload.buildContentForReceipt(
        SignalServiceProtos.ReceiptMessage.Type.READ,
        effectiveTimestamps,
    )
    runMessagingOp("failed to send batch read receipt for $conversationId", false) {
        sendContent(conversationId, content)
    }
    // Also emit per-message for processor compatibility
    for (mid in messageIds) {
        eventsMutable.emit(
            SignalEvent.ReadReceipt(
                conversationId = conversationId,
                messageId = mid,
                timestampMs = ts,
                timestamp = ts,
                isDelivery = false,
            ),
        )
    }
}

suspend fun SignalClient.sendTyping(conversationId: String, isTyping: Boolean) {
    eventsMutable.emit(
        SignalEvent.TypingIndicator(
            conversationId = conversationId,
            senderId = authData?.aci ?: "",
            isTyping = isTyping,
        ),
    )
    val ts = System.currentTimeMillis()
    // TypingMessage.groupId is the 32-byte GroupIdentifier, which the conversation id already encodes.
    val groupId: ByteArray? = SignalProtocol.groupIdentifierOf(conversationId)
    val action = if (isTyping) {
        SignalServiceProtos.TypingMessage.Action.STARTED
    } else {
        SignalServiceProtos.TypingMessage.Action.STOPPED
    }
    val content = SignalPayload.buildContentForTyping(timestamp = ts, action = action, groupId = groupId)
    try {
        sendContent(conversationId, content)
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Exception) {
        Log.status(TAG, "failed to send typing indicator for $conversationId", expected)
    }
}

fun SignalClient.isLoggedIn(): Boolean = isConnected()

/**
 * Download and decrypt an attachment. [key] is the 64-byte combined key from the
 * `AttachmentPointer`, and [digest] its digest when present — both are verified before the
 * plaintext is returned, so a CDN that served the wrong bytes produces null rather than garbage.
 *
 * Note the upload side is not implemented, so nothing in the app produces pointers yet; this handles
 * pointers from real peers.
 */
suspend fun SignalClient.downloadMedia(
    url: String,
    key: ByteArray,
    type: String,
    digest: ByteArray? = null,
    plaintextSize: Int? = null,
): ByteArray? {
    val blob = try {
        // Signal attachments live on cdn.signal.org (Signal's private CA); other hosts hit
        // public CAs. signalTls() is a union factory (Signal roots + system), safe for both.
        val resp = NetworkClient.execute(url, method = "GET", sslSocketFactory = signalTls())
        if (!resp.isSuccess) {
            Log.status(TAG, "attachment download failed: ${resp.status} ${resp.statusMessage}")
            return null
        }
        resp.bytes
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Throwable) {
        Log.status(TAG, "attachment download failed", expected)
        return null
    }
    return try {
        SignalAttachmentCipher.decrypt(blob, key, digest, plaintextSize)
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Throwable) {
        Log.status(TAG, "attachment did not decrypt ($type)", expected)
        null
    }
}

suspend fun SignalClient.refreshPresence(conversationId: String) {
    // Signal has no presence REST; typing/read are only presence cues per verification report §8.
    // Keep as local no-op with PresenceUpdate for UI compatibility; do not hit /api/v1/accounts/*/presence.
    Log.status(TAG, "refreshPresence no-op (Signal has no presence REST; typing/read indicate presence)")
    eventsMutable.emit(SignalEvent.PresenceUpdate(
        conversationId = conversationId,
        isOnline = false,
        lastSeen = System.currentTimeMillis()))
}

/**
 * Share a contact card.
 *
 * Sent as `DataMessage.contact` rather than as a text blob or a vCard attachment, so the recipient can save
 * or call it directly.
 */
suspend fun SignalClient.sendContactCard(
    conversationId: String,
    givenName: String,
    familyName: String?,
    phoneNumbers: List<Pair<String, String?>>,
    emails: List<String>,
): Boolean {
    val contact = SignalPayload.buildSharedContact(
        givenName = givenName,
        familyName = familyName,
        phoneNumbers = phoneNumbers,
        emails = emails,
    ) ?: run {
        Log.status(TAG, "refusing to share a contact with no name and no numbers")
        return false
    }
    val ts = System.currentTimeMillis()
    val (groupKey, groupRev) = groupContextFor(conversationId)
    val dm = SignalPayload.buildDataMessage(
        body = "",
        timestamp = ts,
        contact = contact,
        groupV2MasterKey = groupKey,
        groupV2Revision = groupRev,
    )
    return sendContent(conversationId, SignalPayload.buildContentWithDataMessage(dm))
}

private const val UUID_BYTES = 16
private val MSB_RANGE = 7 downTo 0
private val LSB_RANGE = 15 downTo 8
private const val BYTE_MASK = 0xFFL
private const val BYTE_BITS = 8

private fun SignalClient.uuidStringToBytes(uuid: String): ByteArray {
    val u = java.util.UUID.fromString(uuid)
    val b = ByteArray(UUID_BYTES)
    var msb = u.mostSignificantBits
    var lsb = u.leastSignificantBits
    for (i in MSB_RANGE) { b[i] = (msb and BYTE_MASK).toByte(); msb = msb shr BYTE_BITS }
    for (i in LSB_RANGE) { b[i] = (lsb and BYTE_MASK).toByte(); lsb = lsb shr BYTE_BITS }
    return b
}
