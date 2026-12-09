package com.vayunmathur.notes.data

import com.vayunmathur.library.wearlink.notes.WearNote
import com.vayunmathur.library.wearlink.notes.WearNoteRejection
import com.vayunmathur.library.wearlink.notes.WearNoteTombstone
import com.vayunmathur.library.wearlink.notes.WearNotesProtocol
import com.vayunmathur.library.wearlink.notes.WearNotesSnapshot
import com.vayunmathur.library.wearlink.notes.buildWearSnapshot
import com.vayunmathur.library.wearlink.notes.reflectedOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearNotesStoreTest {
    private fun tempDir(): File = Files.createTempDirectory("wear-notes-store-test").toFile()

    private fun newStore(
        dir: File,
        onFlush: () -> Unit = {},
        onPublishState: () -> Unit = {},
    ): WearNotesStore =
        WearNotesStore(
            filesDir = dir,
            ioDispatcher = Dispatchers.IO,
            onFlushPending = onFlush,
            onPublishWatchState = onPublishState,
        )

    @Test
    fun editNoteRefusesTruncatedBodyTruncatedTitleAndNonTextOnly() =
        runTest {
            val dir = tempDir()
            var flushes = 0
            val store = newStore(dir, onFlush = { flushes++ })
            val snapshot =
                WearNotesSnapshot(
                    generatedAtMillis = 1_000L,
                    notes =
                        listOf(
                            WearNote("ok", "Ok", "Body", updatedAt = 100L),
                            WearNote("bodyTrunc", "Title", "Body", updatedAt = 100L, bodyTruncated = true),
                            WearNote("titleTrunc", "Title", "Body", updatedAt = 100L, titleTruncated = true),
                            WearNote("rich", "Title", "Body", updatedAt = 100L, textOnly = false),
                        ),
                )
            assertTrue(store.setSnapshot(snapshot))

            assertNull(store.editNote("bodyTrunc", "New", "New", nowMillis = 200L))
            assertNull(store.editNote("titleTrunc", "New", "New", nowMillis = 200L))
            assertNull(store.editNote("rich", "New", "New", nowMillis = 200L))
            assertTrue(store.pendingOps.value.isEmpty())
            assertEquals(0, flushes)

            val edited = store.editNote("ok", "Updated", "Updated body", nowMillis = 200L)
            assertNotNull(edited)
            assertEquals(1, store.pendingOps.value.size)
            assertEquals(1, flushes)
            store.awaitPersisted()
        }

    @Test
    fun createAndEditTrimAfterTakePreventingWithBodySyncLoop() =
        runTest {
            val dir = tempDir()
            val store = newStore(dir)
            val boundaryBody = "a".repeat(WearNotesProtocol.MAX_BODY_CHARS - 3) + "   tail"
            val boundaryTitle = "t".repeat(WearNotesProtocol.MAX_TITLE_CHARS - 2) + "  tail"

            val created = store.createNote(boundaryTitle, boundaryBody, nowMillis = 1_000L)
            assertFalse(created.body.endsWith(' '))
            assertFalse(created.title.endsWith(' '))
            assertEquals(WearNotesProtocol.MAX_BODY_CHARS - 3, created.body.length)
            assertEquals(WearNotesProtocol.MAX_TITLE_CHARS - 2, created.title.length)

            // Simulate phone apply via Note.withBody (which trims text blocks) and snapshot round-trip.
            val phoneNote =
                Note(
                    title = created.title,
                    content = created.body,
                    syncId = created.syncId,
                    updatedAt = created.updatedAt,
                ).withBody(NoteBody(listOf(NoteBlock.Text(created.body))))
            val roundTrip =
                buildWearSnapshot(
                    candidates =
                        listOf(
                            WearNote(
                                syncId = phoneNote.syncId,
                                title = phoneNote.title,
                                body = phoneNote.content,
                                updatedAt = phoneNote.updatedAt,
                            ),
                        ),
                    generatedAtMillis = 2_000L,
                )
            assertEquals(1, reflectedOps(roundTrip, store.pendingOps.value).size)
            assertTrue(store.setSnapshot(roundTrip))
            assertTrue(store.pendingOps.value.isEmpty())

            // Same boundary check on editNote.
            val edited = store.editNote(created.syncId, boundaryTitle, boundaryBody, nowMillis = 3_000L)
            assertNotNull(edited)
            assertFalse(edited.body.endsWith(' '))
            assertFalse(edited.title.endsWith(' '))
            store.awaitPersisted()
        }

    @Test
    fun setSnapshotRejectsOlderGenerationAndPersistsAtomically() =
        runTest {
            val dir = tempDir()
            var publishedStates = 0
            val store = newStore(dir, onPublishState = { publishedStates++ })

            assertTrue(
                store.setSnapshot(
                    WearNotesSnapshot(
                        generatedAtMillis = 2_000L,
                        notes = listOf(WearNote("n1", "Newer", "Body", updatedAt = 500L)),
                    ),
                ),
            )
            assertFalse(
                store.setSnapshot(
                    WearNotesSnapshot(
                        generatedAtMillis = 1_999L,
                        notes = listOf(WearNote("n1", "Stale", "Old", updatedAt = 100L)),
                    ),
                ),
            )
            assertEquals(1, publishedStates)
            val currentNotes = store.notes.value
            assertEquals("Newer", currentNotes.single().title)
            assertEquals(2_000L, store.appliedGeneratedAtMillis)

            store.awaitPersisted()
            // No temp files remain after atomic write and a fresh store reloads the exact state.
            val tmpFiles = dir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
            assertTrue(tmpFiles.isEmpty())
            val reloaded = newStore(dir)
            assertEquals(2_000L, reloaded.appliedGeneratedAtMillis)
            val reloadedNotes = reloaded.notes.value
            assertEquals("Newer", reloadedNotes.single().title)
        }

    @Test
    fun pendingOpsEvictViaTombstonesAndRejectionsInTruncatedSnapshot() =
        runTest {
            val dir = tempDir()
            val store = newStore(dir)
            store.setSnapshot(
                WearNotesSnapshot(
                    generatedAtMillis = 1_000L,
                    notes =
                        listOf(
                            WearNote("del1", "To delete", "Body", updatedAt = 100L),
                            WearNote("edit1", "To edit", "Body", updatedAt = 100L),
                            WearNote("rej1", "To reject", "Body", updatedAt = 100L),
                        ),
                ),
            )
            assertTrue(store.deleteNote("del1", nowMillis = 200L))
            assertNotNull(store.editNote("edit1", "Watch edit", "Body", nowMillis = 200L))
            assertNotNull(store.editNote("rej1", "Watch edit", "Body", nowMillis = 200L))
            assertEquals(3, store.pendingOps.value.size)

            val next =
                WearNotesSnapshot(
                    generatedAtMillis = 2_000L,
                    notes = listOf(WearNote("other", "Other", "Body", updatedAt = 900L)),
                    truncated = true,
                    tombstones =
                        listOf(
                            WearNoteTombstone("del1", 200L),
                            WearNoteTombstone("edit1", 300L),
                        ),
                    rejectedOps = listOf(WearNoteRejection("rej1", 200L)),
                )
            assertTrue(store.setSnapshot(next))
            assertTrue(store.pendingOps.value.isEmpty())
            assertEquals(listOf("other"), store.notes.value.map { it.syncId })
            store.awaitPersisted()
        }

    @Test
    fun concurrentMutationsRemainConsistentAndPersistCleanly() =
        runTest {
            val dir = tempDir()
            val store = newStore(dir)
            val jobs =
                (1..20).map { i ->
                    async(Dispatchers.Default) {
                        store.createNote("Note $i", "Body $i", nowMillis = 1_000L + i)
                        store.setSnapshot(
                            WearNotesSnapshot(
                                generatedAtMillis = 2_000L + i,
                                notes = listOf(WearNote("snap$i", "Snap $i", "Body", updatedAt = 500L + i)),
                            ),
                        )
                    }
                }
            jobs.awaitAll()
            store.awaitPersisted()
            val reloaded = newStore(dir)
            assertEquals(store.pendingOps.value.size, reloaded.pendingOps.value.size)
            assertEquals(store.appliedGeneratedAtMillis, reloaded.appliedGeneratedAtMillis)
        }
}
