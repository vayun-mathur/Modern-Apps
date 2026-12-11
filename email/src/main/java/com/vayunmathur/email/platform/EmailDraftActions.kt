package com.vayunmathur.email.platform

import androidx.core.net.toUri
import com.vayunmathur.email.data.DraftEntry
import com.vayunmathur.email.data.EmailOutboxDao
import com.vayunmathur.email.ui.composer.InlineAttachment
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Draft CRUD extracted from [EmailViewModel] to keep it under the function cap. */
class EmailDraftActions(
    private val scope: CoroutineScope,
    private val outboxDao: EmailOutboxDao,
) {
    /** Load a draft for resuming in the composer. */
    suspend fun load(id: Long): DraftEntry? = outboxDao.getDraft(id)

    /** Insert or update a draft; returns its id (new id when [id] is null). */
    fun save(
        id: Long?,
        accountEmail: String,
        to: String,
        cc: String,
        bcc: String,
        subject: String,
        body: String,
        inlineImages: List<InlineAttachment> = emptyList(),
        onSaved: (Long) -> Unit = {},
    ) {
        scope.launch {
            try {
                val rowId = outboxDao.insertDraft(
                    DraftEntry(
                        id = id ?: 0,
                        accountEmail = accountEmail,
                        to = to,
                        cc = cc,
                        bcc = bcc,
                        subject = subject,
                        body = body,
                        inlineImageJson = encodeInlineImages(inlineImages),
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                onSaved(if (id != null && id != 0L) id else rowId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status(TAG, "Failed to save draft: ${ignored.message}", ignored)
            }
        }
    }

    fun delete(id: Long) {
        scope.launch {
            try {
                outboxDao.deleteDraftById(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status(TAG, "Failed to delete draft #$id: ${ignored.message}", ignored)
            }
        }
    }

    /** Holds the draft inline-image JSON codec for [DraftEntry.inlineImageJson]. */
    companion object {
        private const val TAG = "EmailDraftActions"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        @Serializable
        private data class DraftInlineEntry(
            val cid: String,
            val uri: String,
            val mime: String,
            val name: String,
        )

        /**
         * Encode the composer's inline images for [DraftEntry.inlineImageJson].
         * The body HTML carries only `cid:` references, so without this list a
         * reopened draft sends those references with no matching MIME part.
         */
        internal fun encodeInlineImages(images: List<InlineAttachment>): String =
            json.encodeToString(
                images.map {
                    DraftInlineEntry(cid = it.cid, uri = it.uri.toString(), mime = it.mimeType, name = it.fileName)
                },
            )

        /** Decode inline images stored by [encodeInlineImages]; corrupt JSON yields none. */
        fun decodeInlineImages(draft: DraftEntry): List<InlineAttachment> =
            runCatching {
                json.decodeFromString<List<DraftInlineEntry>>(draft.inlineImageJson)
            }.getOrDefault(emptyList()).map {
                InlineAttachment(cid = it.cid, uri = it.uri.toUri(), mimeType = it.mime, fileName = it.name)
            }
    }
}
