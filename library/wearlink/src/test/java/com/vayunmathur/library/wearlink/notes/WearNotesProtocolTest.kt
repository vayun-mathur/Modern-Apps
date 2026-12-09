package com.vayunmathur.library.wearlink.notes

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearNotesProtocolTest {
    private fun note(
        syncId: String,
        updatedAt: Long,
        title: String = "Note $syncId",
        body: String = "Body $syncId",
        deleted: Boolean = false,
        textOnly: Boolean = true,
        bodyTruncated: Boolean = false,
        titleTruncated: Boolean = false,
    ) = WearNote(
        syncId = syncId,
        title = title,
        body = body,
        updatedAt = updatedAt,
        deleted = deleted,
        textOnly = textOnly,
        bodyTruncated = bodyTruncated,
        titleTruncated = titleTruncated,
    )

    @Test
    fun goldenSnapshotAndLegacyDecode() {
        val snapshot =
            WearNotesSnapshot(
                generatedAtMillis = 1_000L,
                notes = listOf(note("abc", 900L, title = "Shopping", body = "Milk")),
            )
        val encoded = WearNotesProtocol.json.encodeToString(snapshot)
        assertEquals(
            """{"generatedAtMillis":1000,"notes":[{"syncId":"abc","title":"Shopping",""" +
                """"body":"Milk","updatedAt":900}]}""",
            encoded,
        )
        // Older snapshot JSON without titleTruncated/tombstones/rejectedOps still decodes cleanly.
        val decoded = WearNotesProtocol.json.decodeFromString<WearNotesSnapshot>(encoded)
        assertEquals(snapshot, decoded)
        assertFalse(decoded.notes.single().titleTruncated)
        assertTrue(decoded.tombstones.isEmpty())
        assertTrue(decoded.rejectedOps.isEmpty())
    }

    @Test
    fun buildWearSnapshotSetsTitleAndBodyTruncatedFlags() {
        val longTitle = "T".repeat(WearNotesProtocol.MAX_TITLE_CHARS + 5)
        val longBody = "B".repeat(WearNotesProtocol.MAX_BODY_CHARS + 5)
        val snapshot =
            buildWearSnapshot(
                candidates =
                    listOf(
                        note("short", 300L, title = "Ok", body = "Ok"),
                        note("titleLong", 200L, title = longTitle, body = "Short body"),
                        note("bodyLong", 100L, title = "Short title", body = longBody),
                    ),
                generatedAtMillis = 500L,
            )
        val byId = snapshot.notes.associateBy { it.syncId }
        val shortNote = byId.getValue("short")
        assertFalse(shortNote.titleTruncated)
        assertFalse(shortNote.bodyTruncated)
        assertTrue(shortNote.isEditableOnWatch())

        val titleLongNote = byId.getValue("titleLong")
        assertEquals(WearNotesProtocol.MAX_TITLE_CHARS, titleLongNote.title.length)
        assertTrue(titleLongNote.titleTruncated)
        assertFalse(titleLongNote.bodyTruncated)
        assertFalse(titleLongNote.isEditableOnWatch())

        val bodyLongNote = byId.getValue("bodyLong")
        assertEquals(WearNotesProtocol.MAX_BODY_CHARS, bodyLongNote.body.length)
        assertFalse(bodyLongNote.titleTruncated)
        assertTrue(bodyLongNote.bodyTruncated)
        assertFalse(bodyLongNote.isEditableOnWatch())
    }

    @Test
    fun deleteSettlesViaTombstoneEvenWhenSnapshotIsTruncated() {
        val candidates =
            (1..(WearNotesProtocol.MAX_NOTES + 10)).map { idx ->
                note("live$idx", idx.toLong() * 10L)
            } + note("deleted1", 999L, deleted = true)

        val snapshot = buildWearSnapshot(candidates, generatedAtMillis = 2_000L)
        assertTrue(snapshot.truncated)
        assertTrue(snapshot.notes.none { it.syncId == "deleted1" })
        assertEquals(listOf(WearNoteTombstone("deleted1", 999L)), snapshot.tombstones)

        val deleteOp = WearNoteOp(WearOpKind.DELETE, note("deleted1", 1_000L, deleted = true))
        assertEquals(listOf(deleteOp), reflectedOps(snapshot, listOf(deleteOp)))
    }

    @Test
    fun deleteBeatenByNewerPhoneEditSettles() {
        val phoneNewer = note("a", 500L, title = "Edited on phone")
        val snapshot = WearNotesSnapshot(1_000L, listOf(phoneNewer))
        val staleDelete = WearNoteOp(WearOpKind.DELETE, note("a", 400L, deleted = true))
        assertEquals(listOf(staleDelete), reflectedOps(snapshot, listOf(staleDelete)))

        // Tie at equal updatedAt: tombstone wins under LWW so delete stays pending until phone applies it.
        val tiedDelete = WearNoteOp(WearOpKind.DELETE, note("a", 500L, deleted = true))
        assertEquals(emptyList(), reflectedOps(snapshot, listOf(tiedDelete)))
    }

    @Test
    fun watchUpsertBeatenOrTiedByPhoneDeleteEvictsAndDoesNotResurrect() {
        val snapshot =
            WearNotesSnapshot(
                generatedAtMillis = 2_000L,
                notes = listOf(note("other", 100L)),
                truncated = true,
                tombstones = listOf(WearNoteTombstone("gone", 500L)),
            )
        val olderUpsert = WearNoteOp(WearOpKind.UPSERT, note("gone", 400L, title = "Old watch edit"))
        val tiedUpsert = WearNoteOp(WearOpKind.UPSERT, note("gone", 500L, title = "Tied watch edit"))
        val newerUpsert = WearNoteOp(WearOpKind.UPSERT, note("gone", 600L, title = "Newer watch edit"))

        assertEquals(
            listOf(olderUpsert, tiedUpsert),
            reflectedOps(snapshot, listOf(olderUpsert, tiedUpsert, newerUpsert)),
        )
        // mergeWearSnapshot must not resurrect "gone" for older/tied upserts.
        assertEquals(
            listOf(note("other", 100L)),
            mergeWearSnapshot(snapshot, listOf(olderUpsert, tiedUpsert)),
        )
    }

    @Test
    fun mergeWearSnapshotKeepsTombstoneSoOlderUpsertCannotResurrectDeletedNote() {
        val snapshot =
            WearNotesSnapshot(
                generatedAtMillis = 1_000L,
                notes = listOf(note("a", 100L, title = "Original")),
            )
        val newerDelete = WearNoteOp(WearOpKind.DELETE, note("a", 300L, deleted = true))
        val olderUpsert = WearNoteOp(WearOpKind.UPSERT, note("a", 200L, title = "Stale"))
        val tiedUpsert = WearNoteOp(WearOpKind.UPSERT, note("a", 300L, title = "Tied"))

        assertEquals(emptyList(), mergeWearSnapshot(snapshot, listOf(newerDelete, olderUpsert)))
        assertEquals(emptyList(), mergeWearSnapshot(snapshot, listOf(newerDelete, tiedUpsert)))

        // A DELETE op even with note.deleted=false still tombstones cleanly.
        val unflaggedDelete = WearNoteOp(WearOpKind.DELETE, note("a", 300L, deleted = false))
        assertEquals(emptyList(), mergeWearSnapshot(snapshot, listOf(unflaggedDelete, olderUpsert)))
    }

    @Test
    fun refusedWatchUpsertEvictsViaRejectedOpsAndNonEditableRemote() {
        val snapshot =
            buildWearSnapshot(
                candidates =
                    listOf(
                        note("rich", 200L, textOnly = false),
                        note("trunc", 200L, body = "b".repeat(WearNotesProtocol.MAX_BODY_CHARS + 10)),
                    ),
                generatedAtMillis = 1_000L,
                rejectedOps = listOf(WearNoteRejection("offWindow", 300L)),
            )
        val richEdit = WearNoteOp(WearOpKind.UPSERT, note("rich", 400L, body = "edit"))
        val truncEdit = WearNoteOp(WearOpKind.UPSERT, note("trunc", 400L, body = "edit"))
        val rejectedOffWindow = WearNoteOp(WearOpKind.UPSERT, note("offWindow", 300L, body = "edit"))
        val newerAfterRejection = WearNoteOp(WearOpKind.UPSERT, note("offWindow", 350L, body = "newer"))

        assertEquals(
            listOf(richEdit, truncEdit, rejectedOffWindow),
            reflectedOps(snapshot, listOf(richEdit, truncEdit, rejectedOffWindow, newerAfterRejection)),
        )
        val merged = mergeWearSnapshot(snapshot, listOf(richEdit, truncEdit, rejectedOffWindow))
        assertEquals(listOf("rich", "trunc"), merged.map { it.syncId })
        assertEquals("Body rich", merged.first { it.syncId == "rich" }.body)
    }

    @Test
    fun buildCapsTombstonesAndBytes() {
        val candidates =
            (1..(WearNotesProtocol.MAX_TOMBSTONES + 30)).map { idx ->
                note("dead$idx", idx.toLong(), deleted = true)
            }
        val snapshot = buildWearSnapshot(candidates, generatedAtMillis = 1_000L)
        assertEquals(WearNotesProtocol.MAX_TOMBSTONES, snapshot.tombstones.size)
        assertEquals("dead${WearNotesProtocol.MAX_TOMBSTONES + 30}", snapshot.tombstones.first().syncId)
        val bytes =
            WearNotesProtocol.json
                .encodeToString(snapshot)
                .encodeToByteArray()
                .size
        assertTrue(bytes <= WearNotesProtocol.MAX_JSON_BYTES)
    }
}
