@file:SuppressLint("PackageStructure")

package com.vayunmathur.openassistant.util

import android.annotation.SuppressLint
import com.vayunmathur.openassistant.data.ConversationDao
import com.vayunmathur.openassistant.data.MessageDao
import com.vayunmathur.openassistant.data.PendingToolCallEntity
import com.vayunmathur.openassistant.domain.PendingToolCall
import com.vayunmathur.openassistant.domain.splitA2ui
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.vayunmathur.openassistant.data.Message as DbMessage

/** Message persistence for [InferenceService], split out of the service class. */
internal class MessageStore(
    private val messageDao: MessageDao,
    private val conversationDao: ConversationDao,
) {
    /** Conversation history, oldest first. */
    suspend fun history(id: Long): List<DbMessage> = messageDao.getByConversation(id)

    /** Stores a finished reply: the prose as its text, any A2UI block beside it. */
    suspend fun storeReply(id: Long, reply: String) {
        val split = splitA2ui(reply, streaming = false)
        val shown = if (split.visible.isBlank() && split.json == null) reply else split.visible
        updateMessage(id, shown, split.json)
    }

    /** Inserts a message and returns its row id. */
    suspend fun upsert(msg: DbMessage): Long = messageDao.upsert(msg)

    /** Replaces a message's text and A2UI payload. */
    suspend fun updateMessage(id: Long, text: String, a2ui: String? = null) {
        val existing = messageDao.getById(id) ?: return
        upsert(existing.copy(text = text, a2ui = a2ui))
    }

    /** Converts a persisted pending tool call back to its domain form. */
    fun pendingToDomain(entity: PendingToolCallEntity): PendingToolCall = PendingToolCall(
        id = entity.id,
        name = entity.toolName,
        args = runCatching {
            Json.parseToJsonElement(entity.argsJson).jsonObject
                .mapValues { it.value.jsonPrimitive.content }
        }.getOrDefault(emptyMap()),
        summary = entity.summary,
        createdAtMillis = entity.createdAt,
        expiresAtMillis = entity.expiresAt,
        consumed = entity.consumed,
    )

    /** Converts a domain pending tool call to its persisted form. */
    fun pendingToEntity(
        pending: PendingToolCall,
        conversationId: Long,
    ): PendingToolCallEntity = PendingToolCallEntity(
        id = pending.id,
        conversationId = conversationId,
        toolName = pending.name,
        argsJson = JsonObject(pending.args.mapValues { JsonPrimitive(it.value) }).toString(),
        summary = pending.summary,
        createdAt = pending.createdAtMillis,
        expiresAt = pending.expiresAtMillis,
        consumed = pending.consumed,
    )

    /** Sets the conversation title. */
    suspend fun updateTitle(id: Long, title: String) {
        val oldConversation = conversationDao.getById(id)
        if (oldConversation != null) {
            conversationDao.upsert(oldConversation.copy(title = title))
        }
    }
}
