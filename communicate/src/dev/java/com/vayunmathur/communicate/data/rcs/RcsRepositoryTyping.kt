package com.vayunmathur.communicate.data.rcs

import android.content.Context
import com.vayunmathur.communicate.data.CommunicateRepository
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fire `display` IMDN reports for unread inbound rows in [conversationId]
 * (§4.2). Called from `markRcsRead` — opening the thread means the messages
 * were displayed. Each row reports once per process (in-memory guard; the
 * row's [RcsCachedMessage.imdnId] is the referenced id). Never throws.
 */
suspend fun CommunicateRepository.sendRcsDisplayReports(
    context: Context,
    conversationId: String,
): Unit = withContext(Dispatchers.IO) {
    if (!RcsFeature.enabled || !RcsSipTransport.canSend()) return@withContext
    runCatching {
        val db = RcsDatabase.getDatabase(context)
        val rows = db.cachedMessageDao().getForConversation(conversationId)
            .filter { !it.outgoing && it.imdnId.isNotBlank() && it.messageId !in reportedDisplay }
        for (row in rows) {
            val report = buildImdnBody(row.imdnId, ImdnDisposition.Displayed)
            val (startLine, headers, content) = RcsSipTransport.buildChatMessage(
                fromUri = "sip:me@rcs",
                toUri = "sip:$conversationId@rcs",
                callId = "${UUID.randomUUID()}@rcs-display",
                body = report,
            )
            if (RcsSipTransport.sendSipMessage(startLine, headers, content)) {
                reportedDisplay.add(row.messageId)
            }
        }
    }
}

private val reportedDisplay =
    java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

/**
 * Cache an inbound row carrying its sender `imdn.Message-ID` (§4.2), so
 * display reports can reference it later.
 */
internal suspend fun CommunicateRepository.cacheInboundRcsWithImdn(
    context: Context,
    conversationId: String,
    body: String,
    senderId: String = "",
    messageId: String = "in-${UUID.randomUUID()}",
    imdnId: String = "",
    ftUrl: String? = null,
    ftMime: String? = null,
) {
    runCatching {
        val db = RcsDatabase.getDatabase(context)
        val now = System.currentTimeMillis()
        // Same redelivery guard as cacheInboundRcs: only a genuinely new
        // messageId may bump the unread count.
        val isNew = db.cachedMessageDao().get(messageId) == null
        db.cachedMessageDao().upsert(
            RcsCachedMessage(
                messageId = messageId,
                conversationId = conversationId,
                body = body,
                timestamp = now,
                outgoing = false,
                senderId = senderId,
                ftUrl = ftUrl,
                ftMime = ftMime,
                imdnId = imdnId,
            ),
        )
        val existing = db.conversationDao().getConversation(conversationId)
        db.conversationDao().upsert(
            (existing ?: RcsConversation(remoteId = conversationId)).copy(
                lastMessageTimestamp = now,
                unreadCount = (existing?.unreadCount ?: 0) + if (isNew) 1 else 0,
            ),
        )
    }
}
