package com.vayunmathur.notes.sync
import com.vayunmathur.library.wearlink.notes.WearNote
import com.vayunmathur.library.wearlink.notes.WearNoteOp
import com.vayunmathur.library.wearlink.notes.WearNoteRejection
import com.vayunmathur.library.wearlink.notes.WearNoteTombstone
import com.vayunmathur.library.wearlink.notes.WearNotesProtocol
import com.vayunmathur.library.wearlink.notes.WearNotesSnapshot
import com.vayunmathur.library.wearlink.notes.WearOpKind
import com.vayunmathur.library.wearlink.notes.buildWearSnapshot
import com.vayunmathur.library.wearlink.notes.isEditableOnWatch
import com.vayunmathur.library.wearlink.notes.mergeWearSnapshot
import com.vayunmathur.library.wearlink.notes.reflectedOps
import com.vayunmathur.library.wearlink.notes.wearNoteWins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString

class WearNotesProtocolTest {

    private fun note(
        syncId: String,
        updatedAt: Long,
        title: String = "Note $syncId",
        body: String = "Body $syncId",
        deleted: Boolean = false,
    ) = WearNote(syncId = syncId, title = title, body = body, updatedAt = updatedAt, deleted = deleted)

    @Test
    fun goldenSnapshotJson() {
        val snapshot = WearNotesSnapshot(
            generatedAtMillis = 1_000L,
            notes = listOf(note("abc", 900L, title = "Shopping", body = "Milk")),
        )
        assertEquals(
            """{"generatedAtMillis":1000,"notes":[{"syncId":"abc","title":"Shopping",""" +
                """"body":"Milk","updatedAt":900}]}""",
            WearNotesProtocol.json.encodeToString(snapshot),
        )
    }

    @Test
    fun goldenOpJson() {
        val op = WearNoteOp(WearOpKind.UPSERT, note("abc", 900L, title = "Shopping", body = "Milk"))
        assertEquals(
            """{"kind":"UPSERT","note":{"syncId":"abc","title":"Shopping","body":"Milk","updatedAt":900}}""",
            WearNotesProtocol.json.encodeToString(op),
        )
    }

    @Test
    fun snapshotAndOpRoundTrip() {
        val snapshot = WearNotesSnapshot(9L, listOf(note("a", 1L), note("b", 2L)), truncated = true)
        assertEquals(
            snapshot,
            WearNotesProtocol.json.decodeFromString<WearNotesSnapshot>(
                WearNotesProtocol.json.encodeToString(snapshot),
            ),
        )
        val op = WearNoteOp(WearOpKind.DELETE, note("a", 3L, deleted = true))
        assertEquals(
            op,
            WearNotesProtocol.json.decodeFromString<WearNoteOp>(
                WearNotesProtocol.json.encodeToString(op),
            ),
        )
    }

    @Test
    fun buildKeepsMostRecentAndDropsDeleted() {
        val snapshot = buildWearSnapshot(
            candidates = listOf(note("old", 100L), note("new", 300L), note("gone", 400L, deleted = true)),
            generatedAtMillis = 500L,
        )
        assertEquals(listOf("new", "old"), snapshot.notes.map { it.syncId })
        assertFalse(snapshot.truncated)
    }

    @Test
    fun buildCapsCountFieldsAndBytes() {
        val candidates = (1..(WearNotesProtocol.MAX_NOTES + 20)).map {
            note("n$it", it.toLong(), title = "t".repeat(300), body = "b".repeat(5_000))
        }
        val snapshot = buildWearSnapshot(candidates, 0L)
        assertTrue(snapshot.notes.size <= WearNotesProtocol.MAX_NOTES)
        assertTrue(snapshot.truncated)
        assertTrue(snapshot.notes.all {
            it.title.length == WearNotesProtocol.MAX_TITLE_CHARS &&
                it.body.length == WearNotesProtocol.MAX_BODY_CHARS && it.bodyTruncated
        })
        val bytes = WearNotesProtocol.json.encodeToString(snapshot).encodeToByteArray().size
        assertTrue(bytes <= WearNotesProtocol.MAX_JSON_BYTES, "snapshot $bytes bytes over cap")
        // Most recent survives the caps.
        assertEquals("n${WearNotesProtocol.MAX_NOTES + 20}", snapshot.notes.first().syncId)
    }

    @Test
    fun lwwNewerWinsOlderLoses() {
        val incumbent = note("a", 200L, title = "Phone")
        assertTrue(wearNoteWins(note("a", 300L, title = "Watch"), incumbent))
        assertFalse(wearNoteWins(note("a", 100L, title = "Watch"), incumbent))
        assertFalse(wearNoteWins(incumbent, incumbent))
    }

    @Test
    fun lwwTieBreaksTombstoneThenLargerText() {
        val live = note("a", 200L, title = "Same", body = "same")
        assertTrue(wearNoteWins(live.copy(deleted = true), live))
        assertFalse(wearNoteWins(live, live.copy(deleted = true)))
        assertTrue(wearNoteWins(live.copy(title = "Zebra"), live))
        assertTrue(wearNoteWins(live.copy(body = "zebra"), live))
    }

    @Test
    fun mergeKeepsWinningPendingOpAndHidesPendingDelete() {
        val snapshot = WearNotesSnapshot(
            1_000L,
            listOf(note("a", 100L, title = "Phone"), note("b", 100L)),
        )
        val edited = note("a", 200L, title = "Watch edit")
        val merged = mergeWearSnapshot(
            snapshot,
            listOf(
                WearNoteOp(WearOpKind.UPSERT, edited),
                WearNoteOp(WearOpKind.DELETE, note("b", 200L, deleted = true)),
            ),
        )
        assertEquals(listOf(edited), merged)
    }

    @Test
    fun mergeDropsPendingOpThatLosesToSnapshot() {
        val phone = note("a", 300L, title = "Phone newer")
        val snapshot = WearNotesSnapshot(1_000L, listOf(phone))
        val stale = note("a", 200L, title = "Watch stale")
        assertEquals(
            listOf(phone),
            mergeWearSnapshot(snapshot, listOf(WearNoteOp(WearOpKind.UPSERT, stale))),
        )
        // Reflected: the stale op is safe to drop; a winning op is not.
        assertEquals(
            listOf(WearNoteOp(WearOpKind.UPSERT, stale)),
            reflectedOps(snapshot, listOf(WearNoteOp(WearOpKind.UPSERT, stale))),
        )
        assertEquals(
            emptyList(),
            reflectedOps(snapshot, listOf(WearNoteOp(WearOpKind.UPSERT, note("a", 400L)))),
        )
        // A delete is reflected once the note is absent from the live snapshot.
        assertEquals(
            1,
            reflectedOps(
                WearNotesSnapshot(1_000L, emptyList()),
                listOf(WearNoteOp(WearOpKind.DELETE, note("a", 200L, deleted = true))),
            ).size,
        )
    }

    @Test
    fun deleteIsNotReflectedByAbsenceFromTruncatedSnapshot() {
        // Truncated means the count/byte caps dropped notes: "a" may still be
        // live on the phone at 100L, just outside the snapshot window. Dropping
        // the pending delete here would lose it, and "a" would resurrect on
        // the watch when a later snapshot includes it again.
        val delete = WearNoteOp(WearOpKind.DELETE, note("a", 200L, deleted = true))
        val truncated = WearNotesSnapshot(1_000L, listOf(note("b", 300L)), truncated = true)
        assertEquals(emptyList(), reflectedOps(truncated, listOf(delete)))
        // The still-pending delete keeps hiding any snapshot copy meanwhile.
        assertEquals(
            listOf(note("b", 300L)),
            mergeWearSnapshot(
                WearNotesSnapshot(1_100L, listOf(note("a", 100L), note("b", 300L))),
                listOf(delete),
            ),
        )
        // A complete snapshot without the note does reflect the delete.
        val complete = WearNotesSnapshot(1_200L, listOf(note("b", 300L)), truncated = false)
        assertEquals(listOf(delete), reflectedOps(complete, listOf(delete)))
        // A truncated snapshot carrying the tombstone also reflects the delete.
        val truncatedWithTombstone = WearNotesSnapshot(
            1_300L,
            listOf(note("b", 300L)),
            truncated = true,
            tombstones = listOf(WearNoteTombstone("a", 200L)),
        )
        assertEquals(listOf(delete), reflectedOps(truncatedWithTombstone, listOf(delete)))
    }

    @Test
    fun titleTruncatedFlagAndEditableCheck() {
        val longTitle = "t".repeat(WearNotesProtocol.MAX_TITLE_CHARS + 1)
        val snapshot = buildWearSnapshot(listOf(note("t1", 100L, title = longTitle)), 200L)
        val wire = snapshot.notes.single()
        assertTrue(wire.titleTruncated)
        assertFalse(wire.bodyTruncated)
        assertFalse(wire.isEditableOnWatch())
    }

    @Test
    fun mergeDoesNotResurrectNoteWhenOlderUpsertFollowsDelete() {
        val snapshot = WearNotesSnapshot(1_000L, listOf(note("a", 100L)))
        val delete = WearNoteOp(WearOpKind.DELETE, note("a", 300L, deleted = true))
        val olderUpsert = WearNoteOp(WearOpKind.UPSERT, note("a", 200L, title = "Resurrect?"))
        assertEquals(emptyList(), mergeWearSnapshot(snapshot, listOf(delete, olderUpsert)))
    }

    @Test
    fun upsertBeatenByTombstoneOrRejectionIsReflected() {
        val snapshot = WearNotesSnapshot(
            generatedAtMillis = 1_500L,
            notes = emptyList(),
            truncated = true,
            tombstones = listOf(WearNoteTombstone("del", 500L)),
            rejectedOps = listOf(WearNoteRejection("rej", 600L)),
        )
        val beatenUpsert = WearNoteOp(WearOpKind.UPSERT, note("del", 450L))
        val rejectedUpsert = WearNoteOp(WearOpKind.UPSERT, note("rej", 600L))
        assertEquals(
            listOf(beatenUpsert, rejectedUpsert),
            reflectedOps(snapshot, listOf(beatenUpsert, rejectedUpsert)),
        )
    }
}
