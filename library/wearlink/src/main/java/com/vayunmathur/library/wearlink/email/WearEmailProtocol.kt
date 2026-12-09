package com.vayunmathur.library.wearlink.email

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Phone <-> watch protocol for the merged Wear OS Email experience.
 *
 * Shared by both sides of the single merged `:email` APK through
 * `:library:wearlink`. Transport is the Watch conduit
 * (`WearLinkClientNode`, appId `email`): the phone publishes a bounded
 * recent-inbox snapshot as a data item, the watch publishes its
 * received state, and watch-originated ops / snapshot requests are
 * messages. The phone app has no IMAP archive/move primitive (only
 * seen-flag, expunge-delete and snooze), so the only watch write op is
 * mark read/unread; offering a fake archive would either delete mail
 * or hide it under a snooze it would resurface from.
 */
object WearEmailProtocol {
    const val SNAPSHOT_PATH = "/email/snapshot"
    const val WATCH_STATE_PATH = "/email/watch-state"
    const val OP_PATH = "/email/op"
    const val REQUEST_SYNC_PATH = "/email/request-sync"
    const val MAX_MESSAGES = 30
    const val MAX_JSON_BYTES = 90_000
    const val MAX_SENDER_CHARS = 80
    const val MAX_SUBJECT_CHARS = 120
    const val MAX_BODY_CHARS = 4_000
    val json: Json = Json { ignoreUnknownKeys = true }
}

/** One inbox message trimmed to watch size. [id] is `account|folder|uid`. */
@Serializable
data class WearEmailMessage(
    val id: String,
    val accountEmail: String,
    val folderName: String,
    val uid: Long,
    val sender: String,
    val subject: String,
    val dateMillis: Long = 0L,
    val isRead: Boolean = false,
    val body: String = "",
    val bodyTruncated: Boolean = false,
)

@Serializable
data class WearEmailSnapshot(
    val generatedAtMillis: Long = 0L,
    val messages: List<WearEmailMessage> = emptyList(),
    val truncated: Boolean = false,
)

@Serializable
data class WearEmailWatchState(
    val appliedGeneratedAtMillis: Long = 0L,
    val messageCount: Int = 0,
    val pendingOps: Int = 0,
)

@Serializable
enum class WearEmailOpKind { MARK_READ }

@Serializable
data class WearEmailOp(
    val kind: WearEmailOpKind,
    val messageId: String,
    val accountEmail: String,
    val folderName: String,
    val uid: Long,
    val read: Boolean,
    val createdAtMillis: Long = 0L,
)

/** Bounded snapshot: newest first, field caps, then count/byte caps drop oldest. */
fun buildWearEmailSnapshot(candidates: List<WearEmailMessage>, generatedAtMillis: Long): WearEmailSnapshot {
    val sorted = candidates.sortedWith(compareByDescending<WearEmailMessage> { it.dateMillis }.thenByDescending { it.uid })
        .map { m ->
            m.copy(
                sender = m.sender.take(WearEmailProtocol.MAX_SENDER_CHARS),
                subject = m.subject.take(WearEmailProtocol.MAX_SUBJECT_CHARS),
                body = m.body.take(WearEmailProtocol.MAX_BODY_CHARS),
                bodyTruncated = m.bodyTruncated || m.body.length > WearEmailProtocol.MAX_BODY_CHARS,
            )
        }
    var kept = sorted.take(WearEmailProtocol.MAX_MESSAGES)
    var truncated = kept.size < sorted.size
    var snapshot = WearEmailSnapshot(generatedAtMillis, kept, truncated)
    while (kept.isNotEmpty() && WearEmailProtocol.json.encodeToString(snapshot).encodeToByteArray().size > WearEmailProtocol.MAX_JSON_BYTES) {
        kept = kept.dropLast(1)
        truncated = true
        snapshot = snapshot.copy(messages = kept, truncated = true)
    }
    return snapshot
}
