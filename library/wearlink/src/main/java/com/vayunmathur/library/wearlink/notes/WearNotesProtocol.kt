package com.vayunmathur.library.wearlink.notes

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Phone <-> watch sync protocol for the Wear OS Notes companion.
 *
 * Shared by the phone (`:notes`) and the watch (`:notes-wear`)
 * through `:library:wearlink`; neither app module depends on the other.
 * Each side's unit tests pin the same golden JSON against this code so a
 * one-sided edit fails loudly.
 *
 * Transport (WearLink, :library:wearlink — RFCOMM, no Play services):
 * - Presence is a completed handshake for [CAPABILITY] (the appId).
 * - Data items: [SNAPSHOT_PATH] phone -> watch (bounded recent notes) and
 *   [WATCH_STATE_PATH] watch -> phone (what the watch applied + pending ops).
 * - Messages: [OP_PATH] watch -> phone (one create/edit/delete) and
 *   [REQUEST_SYNC_PATH] watch -> phone (ask for a fresh snapshot).
 *   Delivery needs a live session; nothing wakes a dead phone process.
 *
 * Conflict policy — last-writer-wins per note, stated plainly: for one
 * `syncId`, the version with the larger `updatedAt` wins on both sides.
 * Ties break deterministically: a tombstone beats a live note, then the
 * lexicographically larger (title, body) wins. Watch edits stamp
 * `max(now, editedVersion.updatedAt + 1)` so an edit always beats the
 * version it was made from, even with a skewed watch clock; an edit made
 * from a stale copy can still lose to a newer phone edit — that is LWW,
 * not merging, and no text merge is attempted or claimed.
 *
 * Honest write scope: the watch body is plain text (`Note.content`). A
 * note whose phone body contains image/ink blocks is flagged
 * `textOnly = false`: the watch renders its text but offers no edit (a
 * text-only replacement would destroy the blocks). Delete is offered for
 * every note — a tombstone destroys nothing the phone cannot still show
 * as deleted — and create/edit only ever produce a single text block on
 * the phone. No watch action claims a write until the phone applies it
 * and the next snapshot reflects it; unreflected ops stay pending.
 */
object WearNotesProtocol {
    /** WearLink appId the phone requires in the peer handshake. */
    const val CAPABILITY = "notes_wear_companion"

    /** Data-item path (phone -> watch): the [WearNotesSnapshot] JSON. */
    const val SNAPSHOT_PATH = "/notes/snapshot"

    /** Data-item path (watch -> phone): the [WearWatchState] JSON. */
    const val WATCH_STATE_PATH = "/notes/watch-state"

    /** Message path (watch -> phone): one [WearNoteOp] JSON. */
    const val OP_PATH = "/notes/op"

    /** Message path (watch -> phone): ask the phone to publish a fresh snapshot. */
    const val REQUEST_SYNC_PATH = "/notes/request-sync"

    /** Most-recent notes in one snapshot; a watch renders a short list. */
    const val MAX_NOTES = 50

    /** Largest snapshot JSON in UTF-8 bytes (near the old 100 KB DataItem ceiling). */
    const val MAX_JSON_BYTES = 90_000

    /** Field caps applied when a snapshot is built. */
    const val MAX_TITLE_CHARS = 120
    const val MAX_BODY_CHARS = 4_000

    /** Bound on recent tombstones carried in one snapshot so deletes settle even when truncated. */
    const val MAX_TOMBSTONES = 100

    /** Bound on phone-refused watch UPSERT records carried in one snapshot. */
    const val MAX_REJECTED_OPS = 50

    /** Wire JSON: unknown keys ignored so a newer side never breaks an older one. */
    val json: Json = Json { ignoreUnknownKeys = true }
}

/** One note trimmed to watch size. [syncId] is the phone note's stable sync identity. */
@Serializable
data class WearNote(
    val syncId: String,
    val title: String,
    /** Plain-text body, capped at [WearNotesProtocol.MAX_BODY_CHARS]. */
    val body: String = "",
    /** Last-writer-wins stamp (epoch millis / hybrid stamp on the phone). */
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    /** False when the phone body has image/ink blocks: watch is read-only for it. */
    val textOnly: Boolean = true,
    /** True when [body] was cut at the cap; the full text stays on the phone. */
    val bodyTruncated: Boolean = false,
    /** True when [title] was cut at the cap; the full text stays on the phone. */
    val titleTruncated: Boolean = false,
)

/** True when this note can be edited on the watch without losing rich blocks or truncated text. */
fun WearNote.isEditableOnWatch(): Boolean = textOnly && !bodyTruncated && !titleTruncated

/** Minimal tombstone entry in a snapshot so watch deletes and delete-vs-upsert LWW settle when truncated. */
@Serializable
data class WearNoteTombstone(
    val syncId: String,
    val updatedAt: Long = 0L,
)

/** Phone-side refusal of a watch UPSERT (rich or truncated note) up to [updatedAt]. */
@Serializable
data class WearNoteRejection(
    val syncId: String,
    val updatedAt: Long = 0L,
)

/** The phone's bounded recent-notes snapshot for the watch ([WearNotesProtocol.SNAPSHOT_PATH]). */
@Serializable
data class WearNotesSnapshot(
    val generatedAtMillis: Long = 0L,
    /** Live notes only, most recently updated first. */
    val notes: List<WearNote> = emptyList(),
    /** True when the count/byte caps dropped notes. */
    val truncated: Boolean = false,
    /** Recent phone tombstones (most recent first) so watch ops settle even when [truncated]. */
    val tombstones: List<WearNoteTombstone> = emptyList(),
    /** Watch UPSERTs refused by the phone so the watch evicts them from pendingOps cleanly. */
    val rejectedOps: List<WearNoteRejection> = emptyList(),
)

/** What the watch last applied, published at [WearNotesProtocol.WATCH_STATE_PATH]. */
@Serializable
data class WearWatchState(
    val appliedGeneratedAtMillis: Long = 0L,
    val noteCount: Int = 0,
    /** Watch-originated ops not yet reflected in a phone snapshot. */
    val pendingOps: Int = 0,
)

/** Kind of a watch-originated change. */
@Serializable
enum class WearOpKind { UPSERT, DELETE }

/** One watch-originated create/edit (UPSERT) or delete (DELETE), as [WearNotesProtocol.OP_PATH]. */
@Serializable
data class WearNoteOp(
    val kind: WearOpKind,
    val note: WearNote,
)

/**
 * True when [candidate] wins over [incumbent] under the stated LWW policy
 * (see [WearNotesProtocol]): larger `updatedAt`, then tombstone, then the
 * lexicographically larger (title, body). Identical versions never win.
 */
fun wearNoteWins(
    candidate: WearNote,
    incumbent: WearNote,
): Boolean {
    if (candidate.updatedAt != incumbent.updatedAt) return candidate.updatedAt > incumbent.updatedAt
    if (candidate.deleted != incumbent.deleted) return candidate.deleted
    if (candidate.title != incumbent.title) return candidate.title > incumbent.title
    return candidate.body > incumbent.body
}

/**
 * Builds a bounded snapshot: most-recently-updated live notes first, field
 * caps applied, recent tombstones and phone rejections attached, then
 * [WearNotesProtocol.MAX_NOTES] and [WearNotesProtocol.MAX_JSON_BYTES]
 * enforced by dropping the oldest kept notes (recent notes — the watch's
 * main screen — survive longest).
 */
fun buildWearSnapshot(
    candidates: List<WearNote>,
    generatedAtMillis: Long,
    rejectedOps: List<WearNoteRejection> = emptyList(),
): WearNotesSnapshot {
    val live =
        candidates
            .filter { !it.deleted }
            .sortedWith(compareByDescending<WearNote> { it.updatedAt }.thenBy { it.syncId })
            .map { note ->
                note.copy(
                    title = note.title.take(WearNotesProtocol.MAX_TITLE_CHARS),
                    body = note.body.take(WearNotesProtocol.MAX_BODY_CHARS),
                    bodyTruncated = note.bodyTruncated || note.body.length > WearNotesProtocol.MAX_BODY_CHARS,
                    titleTruncated = note.titleTruncated || note.title.length > WearNotesProtocol.MAX_TITLE_CHARS,
                )
            }
    val liveIds = live.mapTo(HashSet()) { it.syncId }
    val tombstones =
        candidates
            .asSequence()
            .filter { it.deleted && it.syncId !in liveIds }
            .groupBy { it.syncId }
            .map { (syncId, entries) -> WearNoteTombstone(syncId, entries.maxOf { it.updatedAt }) }
            .sortedWith(compareByDescending<WearNoteTombstone> { it.updatedAt }.thenBy { it.syncId })
            .take(WearNotesProtocol.MAX_TOMBSTONES)
    val rejections =
        rejectedOps
            .groupBy { it.syncId }
            .map { (syncId, entries) -> WearNoteRejection(syncId, entries.maxOf { it.updatedAt }) }
            .sortedWith(compareByDescending<WearNoteRejection> { it.updatedAt }.thenBy { it.syncId })
            .take(WearNotesProtocol.MAX_REJECTED_OPS)
    var kept = live.take(WearNotesProtocol.MAX_NOTES)
    var truncated = kept.size < live.size
    var keptTombstones = tombstones
    var keptRejections = rejections
    var snapshot =
        WearNotesSnapshot(
            generatedAtMillis = generatedAtMillis,
            notes = kept,
            truncated = truncated,
            tombstones = keptTombstones,
            rejectedOps = keptRejections,
        )
    while (WearNotesProtocol.json
            .encodeToString(snapshot)
            .encodeToByteArray()
            .size > WearNotesProtocol.MAX_JSON_BYTES
    ) {
        when {
            kept.isNotEmpty() -> {
                kept = kept.dropLast(1)
                truncated = true
            }
            keptTombstones.isNotEmpty() -> keptTombstones = keptTombstones.dropLast(1)
            keptRejections.isNotEmpty() -> keptRejections = keptRejections.dropLast(1)
            else -> break
        }
        snapshot =
            snapshot.copy(
                notes = kept,
                truncated = truncated,
                tombstones = keptTombstones,
                rejectedOps = keptRejections,
            )
    }
    return snapshot
}

/**
 * Merges a phone [snapshot] into the watch's local view: a pending
 * watch-originated op wins over the snapshot copy of the same note when
 * [wearNoteWins] says so (the phone has not applied/reflected it yet);
 * otherwise the snapshot is truth. Pending deletes and snapshot tombstones
 * remain in the merge map during folding so an older UPSERT cannot resurrect
 * a deleted note, and tombstones are stripped from the returned list.
 * Result is most-recent first and contains no tombstones.
 */
fun mergeWearSnapshot(
    snapshot: WearNotesSnapshot,
    pendingOps: List<WearNoteOp>,
): List<WearNote> {
    val byId = snapshot.notes.associateBy { it.syncId }.toMutableMap()
    for (tombstone in snapshot.tombstones) {
        if (tombstone.syncId !in byId) {
            byId[tombstone.syncId] =
                WearNote(
                    syncId = tombstone.syncId,
                    title = "",
                    updatedAt = tombstone.updatedAt,
                    deleted = true,
                )
        }
    }
    val rejectionById = snapshot.rejectedOps.associateBy { it.syncId }
    for (op in pendingOps) {
        val local = op.note.copy(deleted = op.note.deleted || op.kind == WearOpKind.DELETE)
        val remote = byId[local.syncId]
        val refused = isUpsertRefused(op.kind, local, remote, rejectionById[local.syncId])
        if (!refused && (remote == null || wearNoteWins(local, remote))) {
            byId[local.syncId] = local
        }
    }
    return byId.values
        .filter { !it.deleted }
        .sortedWith(compareByDescending<WearNote> { it.updatedAt }.thenBy { it.syncId })
}

/** Ops already reflected or refused by [snapshot] and safe to drop from pendingOps. */
fun reflectedOps(
    snapshot: WearNotesSnapshot,
    pendingOps: List<WearNoteOp>,
): List<WearNoteOp> {
    val liveById = snapshot.notes.associateBy { it.syncId }
    val tombstoneById = snapshot.tombstones.associateBy { it.syncId }
    val rejectionById = snapshot.rejectedOps.associateBy { it.syncId }
    return pendingOps.filter { op ->
        val syncId = op.note.syncId
        val remote = liveById[syncId]
        val tombstone = tombstoneById[syncId]
        when (op.kind) {
            WearOpKind.DELETE -> isDeleteReflected(op.note, remote, tombstone, snapshot.truncated)
            WearOpKind.UPSERT -> isUpsertReflected(op.note, remote, tombstone, rejectionById[syncId])
        }
    }
}

private fun isUpsertRefused(
    kind: WearOpKind,
    local: WearNote,
    remote: WearNote?,
    rejection: WearNoteRejection?,
): Boolean {
    if (kind != WearOpKind.UPSERT) return false
    if (rejection != null && rejection.updatedAt >= local.updatedAt) return true
    return remote != null && !remote.deleted && !remote.isEditableOnWatch()
}

private fun isDeleteReflected(
    deleteNote: WearNote,
    remote: WearNote?,
    tombstone: WearNoteTombstone?,
    truncated: Boolean,
): Boolean =
    when {
        remote != null -> !wearNoteWins(deleteNote.copy(deleted = true), remote)
        tombstone != null -> true
        else -> !truncated
    }

private fun isUpsertReflected(
    upsertNote: WearNote,
    remote: WearNote?,
    tombstone: WearNoteTombstone?,
    rejection: WearNoteRejection?,
): Boolean =
    when {
        rejection != null && rejection.updatedAt >= upsertNote.updatedAt -> true
        tombstone != null && tombstone.updatedAt >= upsertNote.updatedAt -> true
        remote == null -> false
        !remote.isEditableOnWatch() -> true
        else -> !wearNoteWins(upsertNote, remote)
    }
