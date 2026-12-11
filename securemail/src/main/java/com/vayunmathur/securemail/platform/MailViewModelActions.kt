package com.vayunmathur.securemail.platform

import android.util.Base64
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.StoredMessage
import com.vayunmathur.securemail.domain.mail.MessageEnvelope
import com.vayunmathur.securemail.domain.mail.MimeCodec

/** Moves messages to the trash folder. */
fun MailViewModel.moveToTrash(ids: List<String>) = moveTo(ids, MailFolder.TRASH)

/** Moves messages to [folder]. */
fun MailViewModel.moveTo(ids: List<String>, folder: MailFolder) = io { repo.messageDao().moveTo(ids, folder) }

/** Restores messages from trash to the inbox. */
fun MailViewModel.restoreFromTrash(ids: List<String>) = moveTo(ids, MailFolder.INBOX)

/** Permanently deletes messages. */
fun MailViewModel.deleteForever(ids: List<String>) = io { repo.messageDao().deleteAll(ids) }

/** Sets the read flag on messages. */
fun MailViewModel.setRead(ids: List<String>, read: Boolean) = io { repo.messageDao().setRead(ids, read) }

/** Marks one message read. */
fun MailViewModel.markRead(id: String) = io { repo.messageDao().markRead(id) }

/** Extracts the raw PGP bytes from an RFC 3156 multipart/encrypted envelope. */
internal fun extractPgpPayload(envelope: ByteArray): ByteArray? {
    val b64 = MimeCodec.extractPgpPayloadB64(envelope) ?: return null
    return try {
        Base64.decode(b64, Base64.DEFAULT)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** The list-display envelope for a stored message. */
fun MailViewModel.envelopeOf(stored: StoredMessage): MessageEnvelope = MessageEnvelope(
    id = stored.id,
    from = stored.from,
    to = runCatching {
        stored.toJson.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }.getOrDefault(listOf(state.address)),
    dateMillis = stored.dateMillis,
    messageId = stored.messageId,
    unencrypted = stored.unencrypted,
)
