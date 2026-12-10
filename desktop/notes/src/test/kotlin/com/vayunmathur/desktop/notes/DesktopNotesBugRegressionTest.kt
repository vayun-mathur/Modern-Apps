package com.vayunmathur.desktop.notes

import com.vayunmathur.desktop.notes.systemsinks.FakeRelayTransport
import com.vayunmathur.everysync.core.crypto.AesGcm
import com.vayunmathur.everysync.core.data.RemoteNote
import com.vayunmathur.everysync.core.network.appendRecords
import com.vayunmathur.everysync.core.network.blobChannel
import com.vayunmathur.everysync.core.network.recordChannel
import com.vayunmathur.everysync.core.sync.adapters.NoteKind
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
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
    }

    @Test
    fun noteSyncAbortsOnPartialUndecryptableLogAndHandlesCorruptLocalFileWithoutCrashing() = runBlocking {
        val dir = tempDir("notesync-partial")
        val transport = FakeRelayTransport()
        val key1 = AesGcm.newContentKey()
        val key2 = AesGcm.newContentKey()
        val channel = recordChannel("notes", "v1")
        transport.appendRecords(channel, key1, listOf(NoteKind.toJson(RemoteNote(uid = "n1", title = "V1", updatedAt = 100L))))
        transport.appendRecords(channel, key2, listOf(NoteKind.toJson(RemoteNote(uid = "n2", title = "V2", updatedAt = 200L))))

        val sync = NoteSync(transport, dir, FileBlobStore(dir, "v1"))
        val res = sync.syncOnce("v1", key1)
        assertFalse(res.notes.ok, "partial undecryptable log must abort")

        // Corrupt local notes file must return ok=false instead of crashing with uncaught LocalReadException
        val dir2 = tempDir("notesync-corrupt")
        File(dir2, "notes-v2.json").writeText("{not valid json")
        val res2 = NoteSync(FakeRelayTransport(), dir2, FileBlobStore(dir2, "v2")).syncOnce("v2", key1)
        assertFalse(res2.notes.ok)
        assertEquals(0, res2.notes.localCount)
    }

    @Test
    fun noteSyncFoldsOutOfOrderAppendsByLwwAndVerifiesBlobSha256() = runBlocking {
        val dir = tempDir("notesync-lww")
        val transport = FakeRelayTransport()
        val key = AesGcm.newContentKey()
        val channel = recordChannel("notes", "v1")
        // Newer edit appended first, older edit appended second (out-of-order offline reconnect)
        transport.appendRecords(channel, key, listOf(
            NoteKind.toJson(RemoteNote(uid = "n1", title = "Newer", updatedAt = 500L)),
            NoteKind.toJson(RemoteNote(uid = "n1", title = "Older", updatedAt = 100L)),
        ))
        // Corrupt blob with mismatched sha256 + traversal blob name must both be skipped
        val badSha = """{"name":"img.png","sha256":"0000","bytesB64":"${Base64.encode("abc".encodeToByteArray())}","updatedAt":10}"""
        val traversal = """{"name":"../escape.png","sha256":"","bytesB64":"${Base64.encode("abc".encodeToByteArray())}","updatedAt":10}"""
        transport.appendRecords(blobChannel("v1"), key, listOf(badSha, traversal))

        val store = FileBlobStore(dir, "v1")
        val res = NoteSync(transport, dir, store).syncOnce("v1", key)
        assertTrue(res.notes.ok)
        assertEquals("Newer", NoteVault(dir, "v1").listLocal("v1").single().title)
        assertNull(store.read("img.png"))
        assertFalse(File(File(dir, "blobs"), "escape.png").exists())
    }
}
