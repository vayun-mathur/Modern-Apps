package com.vayunmathur.library.wearlink.securemail

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Phone <-> watch protocol for the merged Wear OS SecureMail experience.
 *
 * Security model (stricter, deliberate): PGP private keys and the
 * biometric-gated passphrase stay on the phone, and decrypted content
 * never leaves the phone. The snapshot therefore carries envelope
 * metadata only (date, read state, folder, whether the phone has
 * decrypted the message, and sender ONLY when [WearSecureMessage.unencrypted]
 * is true; encrypted messages send an empty sender because the From header
 * is inside the PGP payload) — no subject, no body, no preview, and no
 * decrypted PGP sender identity ever exists on the wire. The watch detail
 * shows that metadata plus Open on phone; the only watch write op is mark
 * read/unread, which needs no decrypted data.
 */
object WearSecureMailProtocol {
    const val SNAPSHOT_PATH = "/securemail/snapshot"
    const val WATCH_STATE_PATH = "/securemail/watch-state"
    const val OP_PATH = "/securemail/op"
    const val REQUEST_SYNC_PATH = "/securemail/request-sync"
    const val MAX_MESSAGES = 30
    const val MAX_JSON_BYTES = 90_000
    const val MAX_SENDER_CHARS = 80
    val json: Json = Json { ignoreUnknownKeys = true }
}

/** Envelope metadata only — see [WearSecureMailProtocol] for why there is no subject/body. */
@Serializable
data class WearSecureMessage(
    val id: String,
    val sender: String,
    val dateMillis: Long = 0L,
    val isRead: Boolean = false,
    val folder: String = "INBOX",
    val hasDecryptedBody: Boolean = false,
    val unencrypted: Boolean = false,
)

@Serializable
data class WearSecureMailSnapshot(
    val generatedAtMillis: Long = 0L,
    val messages: List<WearSecureMessage> = emptyList(),
    val truncated: Boolean = false,
)

@Serializable
data class WearSecureMailWatchState(
    val appliedGeneratedAtMillis: Long = 0L,
    val messageCount: Int = 0,
    val pendingOps: Int = 0,
)

@Serializable
enum class WearSecureMailOpKind { MARK_READ }

@Serializable
data class WearSecureMailOp(
    val kind: WearSecureMailOpKind,
    val messageId: String,
    val read: Boolean,
    val createdAtMillis: Long = 0L,
)

/** Bounded metadata snapshot: newest first, encrypted sender redacted, sender cap, then count/byte caps. */
fun buildWearSecureMailSnapshot(candidates: List<WearSecureMessage>, generatedAtMillis: Long): WearSecureMailSnapshot {
    val sorted = candidates.sortedByDescending { it.dateMillis }
        .map {
            val safeSender = if (it.unencrypted) it.sender.take(WearSecureMailProtocol.MAX_SENDER_CHARS) else ""
            it.copy(sender = safeSender)
        }
    var kept = sorted.take(WearSecureMailProtocol.MAX_MESSAGES)
    var truncated = kept.size < sorted.size
    var snapshot = WearSecureMailSnapshot(generatedAtMillis, kept, truncated)
    while (kept.isNotEmpty() && WearSecureMailProtocol.json.encodeToString(snapshot).encodeToByteArray().size > WearSecureMailProtocol.MAX_JSON_BYTES) {
        kept = kept.dropLast(1)
        truncated = true
        snapshot = snapshot.copy(messages = kept, truncated = true)
    }
    return snapshot
}
