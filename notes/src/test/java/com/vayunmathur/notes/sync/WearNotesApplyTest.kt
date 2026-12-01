package com.vayunmathur.notes.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.data.NoteBody
import com.vayunmathur.notes.data.NotesRepository
import com.vayunmathur.notes.data.withBody
import com.vayunmathur.library.wearlink.notes.WearNote
import com.vayunmathur.library.wearlink.notes.WearNoteOp
import com.vayunmathur.library.wearlink.notes.WearNotesProtocol
import com.vayunmathur.library.wearlink.notes.WearOpKind
import com.vayunmathur.notes.seedNotesDb
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Phone-side application of watch ops: LWW, tombstones, rich-note refusal. */
@RunWith(RobolectricTestRunner::class)
class WearNotesApplyTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val repo: NotesRepository get() = seedNotesDb(context)
    private val sync: WearNotesSync get() = WearNotesSync.get(context)

    @BeforeTest
    fun purge() = runTest { repo.purge() }

    private fun op(kind: WearOpKind, syncId: String, updatedAt: Long, title: String = "W", body: String = "watch body") =
        WearNoteOp(kind, WearNote(syncId = syncId, title = title, body = body, updatedAt = updatedAt))

    @Test
    fun watchCreateBecomesRealTextNote() = runTest {
        assertTrue(sync.applyWearOp(op(WearOpKind.UPSERT, "w1", 1_000L)))
        val note = repo.getBySyncId("w1")!!
        assertEquals("W", note.title)
        assertEquals("watch body", note.content)
        assertEquals(1_000L, note.updatedAt)
        assertFalse(note.deleted)
    }

    @Test
    fun staleEditLosesAndNewerEditWins() = runTest {
        repo.upsertRaw(Note(title = "Phone", content = "phone", syncId = "e1", updatedAt = 2_000L))
        assertFalse(sync.applyWearOp(op(WearOpKind.UPSERT, "e1", 1_500L, title = "Stale")))
        assertEquals("Phone", repo.getBySyncId("e1")!!.title)
        assertTrue(sync.applyWearOp(op(WearOpKind.UPSERT, "e1", 2_500L, title = "Watch newer")))
        val note = repo.getBySyncId("e1")!!
        assertEquals("Watch newer", note.title)
        assertEquals(2_500L, note.updatedAt)
    }

    @Test
    fun watchDeleteTombstones() = runTest {
        repo.upsertRaw(Note(title = "Phone", content = "phone", syncId = "d1", updatedAt = 2_000L))
        assertTrue(sync.applyWearOp(op(WearOpKind.DELETE, "d1", 3_000L)))
        assertTrue(repo.getBySyncId("d1")!!.deleted)
        assertTrue(repo.getAll().isEmpty())
        // Deleting a note the phone never had changes nothing.
        assertFalse(sync.applyWearOp(op(WearOpKind.DELETE, "missing", 3_000L)))
    }

    @Test
    fun watchEditRefusedWhenSnapshotTruncatedTheBody() = runTest {
        // The phone publishes at most MAX_BODY_CHARS of this note, so a
        // watch edit is built from the truncated copy alone. Applying it
        // would replace the full body and silently lose the unseen tail.
        val fullBody = "a".repeat(WearNotesProtocol.MAX_BODY_CHARS) + "TAIL"
        repo.upsertRaw(Note(title = "Long", content = fullBody, syncId = "long1", updatedAt = 2_000L))
        val truncatedEdit = op(
            WearOpKind.UPSERT,
            "long1",
            3_000L,
            title = "Long",
            body = "edited " + "a".repeat(100),
        )
        assertFalse(sync.applyWearOp(truncatedEdit))
        val note = repo.getBySyncId("long1")!!
        assertEquals(fullBody, note.content)
        assertEquals(2_000L, note.updatedAt)
        // Delete remains allowed: a tombstone loses no body text.
        assertTrue(sync.applyWearOp(op(WearOpKind.DELETE, "long1", 4_000L)))
    }

    @Test
    fun watchEditRefusedWhenSnapshotTruncatedTheTitle() = runTest {
        val fullTitle = "T".repeat(WearNotesProtocol.MAX_TITLE_CHARS) + "X"
        repo.upsertRaw(Note(title = fullTitle, content = "short", syncId = "longt", updatedAt = 2_000L))
        assertFalse(
            sync.applyWearOp(
                op(WearOpKind.UPSERT, "longt", 3_000L, title = fullTitle.take(WearNotesProtocol.MAX_TITLE_CHARS), body = "edited"),
            ),
        )
        assertEquals(fullTitle, repo.getBySyncId("longt")!!.title)
        assertEquals("short", repo.getBySyncId("longt")!!.content)
    }

    @Test
    fun watchEditRefusedForExplicitlyTruncatedIncomingBody() = runTest {
        repo.upsertRaw(Note(title = "Phone", content = "phone", syncId = "trunc1", updatedAt = 2_000L))
        val op = WearNoteOp(
            WearOpKind.UPSERT,
            WearNote(
                syncId = "trunc1",
                title = "Phone",
                body = "partial",
                updatedAt = 3_000L,
                bodyTruncated = true,
            ),
        )
        assertFalse(sync.applyWearOp(op))
        assertEquals("phone", repo.getBySyncId("trunc1")!!.content)
    }

    @Test
    fun watchEditRefusedForInkNoteButDeleteAllowed() = runTest {
        val ink = Note(title = "Sketch", content = "", syncId = "ink1", updatedAt = 2_000L)
            .withBody(NoteBody(listOf(NoteBlock.Ink())))
        repo.upsertRaw(ink)
        assertFalse(sync.applyWearOp(op(WearOpKind.UPSERT, "ink1", 3_000L, title = "Overwrite")))
        assertEquals("Sketch", repo.getBySyncId("ink1")!!.title)
        assertTrue(sync.applyWearOp(op(WearOpKind.DELETE, "ink1", 3_000L)))
        assertTrue(repo.getBySyncId("ink1")!!.deleted)
    }
}
