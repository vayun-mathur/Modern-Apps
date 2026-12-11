package com.vayunmathur.desktop.notes

import com.vayunmathur.desktop.notes.systemsinks.FakeRelayTransport
import com.vayunmathur.desktop.notes.systemsinks.linux.EdsCalendarSink
import com.vayunmathur.desktop.notes.systemsinks.windows.WindowsCalendarMirror
import com.vayunmathur.everysync.core.crypto.AesGcm
import com.vayunmathur.everysync.core.data.RemoteNote
import com.vayunmathur.everysync.core.data.RemoteTodo
import com.vayunmathur.everysync.core.network.appendRecords
import com.vayunmathur.everysync.core.network.blobChannel
import com.vayunmathur.everysync.core.network.recordChannel
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.SyncDigest
import com.vayunmathur.everysync.core.sync.adapters.NoteKind
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class DesktopNotesBugRegressionTest {

    private fun tempDir(prefix: String): File =
        File(System.getProperty("java.io.tmpdir"), "$prefix-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun fileBlobStoreRejectsPathTraversal() {
        val dir = tempDir("blob-trav")
        val store = FileBlobStore(dir, "v1")
        val victim = File(dir, "victim.txt").apply { writeText("keep") }
        store.write("../../victim.txt", "pwn".encodeToByteArray())
        store.delete("../../victim.txt")
        assertEquals("keep", victim.readText())
        assertNull(store.read("../../victim.txt"))

        assertFailsWith<IllegalArgumentException> { FileBlobStore(dir, "../escape") }
    }

    @Test
    fun noteSyncAbortsOnPartialUndecryptableLogAndHandlesCorruptLocalFileWithoutCrashing() = runBlocking {
        val dir = tempDir("notesync-partial")
        val transport = FakeRelayTransport()
        val key1 = AesGcm.newContentKey()
        val key2 = AesGcm.newContentKey()
        val channel = recordChannel("notes", "v1")
        transport.appendRecords(
            channel,
            key1,
            listOf(NoteKind.toJson(RemoteNote(uid = "n1", title = "V1", updatedAt = 100L))),
        )
        transport.appendRecords(
            channel,
            key2,
            listOf(NoteKind.toJson(RemoteNote(uid = "n2", title = "V2", updatedAt = 200L))),
        )

        val sync = NoteSync(transport, dir, FileBlobStore(dir, "v1"))
        val res = sync.syncOnce("v1", key1)
        assertFalse(res.notes.ok, "partial undecryptable log must abort")

        // Corrupt local notes file must return ok=false without crashing or leaking note content.
        val dir2 = tempDir("notesync-corrupt")
        val corruptFile = File(dir2, "notes-v2.json")
        corruptFile.writeText("""[{"uid":"n1","content":"PRIVATE_DIARY_TEXT_777"""")
        val ex = assertFailsWith<LocalReadException> { NoteVault(dir2, "v2").listLocal("v2") }
        assertFalse(ex.message.orEmpty().contains("PRIVATE_DIARY_TEXT_777"))
        val res2 = NoteSync(FakeRelayTransport(), dir2, FileBlobStore(dir2, "v2")).syncOnce("v2", key1)
        assertFalse(res2.notes.ok)
        assertEquals(0, res2.notes.localCount)
        assertTrue(corruptFile.readText().contains("PRIVATE_DIARY_TEXT_777"))
    }

    @Test
    fun noteSyncFoldsOutOfOrderAppendsByLwwAndVerifiesBlobSha256() = runBlocking {
        val dir = tempDir("notesync-lww")
        val transport = FakeRelayTransport()
        val key = AesGcm.newContentKey()
        val channel = recordChannel("notes", "v1")
        // Newer edit appended first, older edit appended second (out-of-order offline reconnect)
        transport.appendRecords(
            channel,
            key,
            listOf(
                NoteKind.toJson(RemoteNote(uid = "n1", title = "Newer", updatedAt = 500L)),
                NoteKind.toJson(RemoteNote(uid = "n1", title = "Older", updatedAt = 100L)),
            ),
        )
        // Corrupt blob with mismatched sha256 + traversal blob name skipped; uppercase valid sha256 accepted.
        val bytes = "abc".encodeToByteArray()
        val upperSha = SyncDigest.sha256Hex(bytes).uppercase()
        val badSha = """{"name":"img.png","sha256":"0000","bytesB64":"${Base64.encode(bytes)}","updatedAt":10}"""
        val goodUpper = """{"name":"ok.png","sha256":"$upperSha","bytesB64":"${Base64.encode(bytes)}","updatedAt":10}"""
        val traversal = """{"name":"../escape.png","sha256":"","bytesB64":"${Base64.encode(bytes)}","updatedAt":10}"""
        transport.appendRecords(blobChannel("v1"), key, listOf(badSha, goodUpper, traversal))

        val store = FileBlobStore(dir, "v1")
        val res = NoteSync(transport, dir, store).syncOnce("v1", key)
        assertTrue(res.notes.ok)
        assertEquals("Newer", NoteVault(dir, "v1").listLocal("v1").single().title)
        assertNull(store.read("img.png"))
        assertEquals("abc", store.read("ok.png")?.decodeToString())
        assertFalse(File(File(dir, "blobs"), "escape.png").exists())
    }

    @Test
    fun deletedNoteDoesNotUploadReferencedBlobs() = runBlocking {
        val dir = tempDir("notesync-del-blob")
        val transport = FakeRelayTransport()
        val key = AesGcm.newContentKey()
        val blocks = """{"blocks":[{"type":"image","fileName":"gone.png"}]}"""
        NoteVault(dir, "v1").upsert(
            "v1",
            RemoteNote(uid = "n1", title = "Deleted", blocksJson = blocks, deleted = true, updatedAt = 100L),
        )
        val store = FileBlobStore(dir, "v1")
        store.write("gone.png", "secret-img".encodeToByteArray())

        val res = NoteSync(transport, dir, store).syncOnce("v1", key)
        assertEquals(0, res.blobs?.pushed)
        assertTrue(transport.appendedPlaintexts(blobChannel("v1"), key).isEmpty())
    }

    @Test
    fun todoProjectionPreservesBracketLinesUpdatesDoneAndIgnoresDeleted() = runBlocking {
        val dir = tempDir("todo-proj")
        val todos = TodoView(dir, "v1")
        todos.upsert("v1", RemoteTodo(uid = "t1", title = "Read", notes = "init", done = false, updatedAt = 10L))

        // Note body starting with '[' (markdown link) without [todo]/[done] header is preserved verbatim.
        todos.updateTodoFromNote(RemoteNote(uid = "todo:t1", title = "Read", content = "[spec](https://example.com)"))
        assertEquals("[spec](https://example.com)", todos.listLocal("v1").single().notes)
        assertFalse(todos.listLocal("v1").single().done)

        // Toggling [done] and due= in the header writes back cleanly.
        todos.updateTodoFromNote(RemoteNote(uid = "todo:t1", title = "Read", content = "[done] due=12345\n\nfinished"))
        val updated = todos.listLocal("v1").single()
        assertTrue(updated.done)
        assertEquals(12345L, updated.dueAt)
        assertEquals("finished", updated.notes)

        // Edits to a tombstoned todo are ignored.
        todos.delete("v1", "t1")
        todos.updateTodoFromNote(RemoteNote(uid = "todo:t1", title = "Resurrect?", content = "[todo]\n\nno"))
        assertEquals("Read", todos.listLocal("v1").single().title)
        assertTrue(todos.listLocal("v1").single().deleted)
    }

    @Test
    fun storesRejectVaultTraversalRecoverCorruptSnapshotsAndSetOwnerOnlyPerms() = runBlocking {
        val dir = tempDir("notes-sec")
        assertFailsWith<IllegalArgumentException> { NoteVault(dir, "../bad") }
        assertFailsWith<IllegalArgumentException> { TodoView(dir, "a/b") }
        assertFailsWith<IllegalArgumentException> { EdsCalendarSink(dir, "..") }
        assertFailsWith<IllegalArgumentException> { WindowsCalendarMirror(dir, "bad:id") }

        val vault = NoteVault(dir, "v1")
        assertFailsWith<IllegalArgumentException> { vault.upsert("other", RemoteNote(uid = "n1")) }

        // Corrupt snapshot file (invalid UTF-8) recovers cleanly without crashing sync.
        File(dir, "snapshots-note-v1.tsv").writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        assertTrue(vault.loadBaseline().isEmpty())

        vault.upsert("v1", RemoteNote(uid = "n1", title = "Private", content = "secret", updatedAt = 1L))
        val secStore = FileSecureStore(dir)
        secStore.setBytes("identity", byteArrayOf(9, 8, 7))
        val blobs = FileBlobStore(dir, "v1")
        blobs.write("pic.png", byteArrayOf(1, 2))

        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            val notePath = File(dir, "notes-v1.json").toPath()
            val idPath = File(File(dir, "secure"), "identity").toPath()
            val blobPath = File(File(File(dir, "blobs"), "v1"), "pic.png").toPath()
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(notePath)))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(idPath)))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(blobPath)))
        }
    }
}
