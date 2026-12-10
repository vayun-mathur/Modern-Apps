package com.vayunmathur.backup.data.files

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.backup.data.backend.BackupBackend
import com.vayunmathur.backup.data.backend.BackupRepository
import com.vayunmathur.backup.data.backend.InMemoryBackend
import com.vayunmathur.backup.domain.crypto.Crypto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.io.InputStream
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class FileBackupManagerTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val key = ByteArray(32) { (it + 2).toByte() }

    private fun setup(): Triple<BackupRepository, InMemoryBackend, FileBackupManager> {
        val backend = InMemoryBackend()
        val repo = BackupRepository(backend, Crypto(key))
        return Triple(repo, backend, FileBackupManager(ctx, repo))
    }

    @Test fun backupWithNoMediaWritesEmptyIndex() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        val progress = mutableListOf<Pair<Int, Int>>()
        val count = manager.backupAll { d, t -> progress.add(d to t) }
        assertEquals(0, count)
        assertTrue(progress.isNotEmpty()); assertEquals(0 to 0, progress.first())
        assertEquals(emptyList(), manager.listBackedUp())
        assertTrue(repo.exists("files/index.json"))
    }

    @Test fun emptyRunPreservesPreviousManifest() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        // A previous backup exists; a later run that enumerates no media
        // (e.g. media permission revoked) must not wipe its manifest and
        // orphan the blobs it points at.
        val entry = FileEntry("id1", "photo.jpg", "Pictures/", "image/jpeg", 3, 100L, "image")
        repo.writeEncrypted("files/index.json", Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(entry))).toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("id1"), "abc".toByteArray())
        assertEquals(0, manager.backupAll())
        assertEquals(listOf(entry), manager.listBackedUp())
    }

    @Test fun corruptIndexYieldsEmptyList() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        repo.writeEncrypted("files/index.json", "not json".toByteArray())
        assertEquals(emptyList(), manager.listBackedUp())
    }

    @Test fun restoreWritesDecryptedFiles() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        val entries = listOf(
            FileEntry("id1", "photo.jpg", "Pictures/", "image/jpeg", 3, 100L, "image"),
            FileEntry("id2", "song.mp3", "Music/", "audio/mpeg", 4, 200L, "audio"),
            FileEntry("missing", "gone.bin", "", "application/octet-stream", 1, 0L, "image"),
        )
        repo.writeEncrypted("files/index.json", Json.encodeToString(FileIndex.serializer(), FileIndex(entries)).toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("id1"), "abc".toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("id2"), "wxyz".toByteArray())
        assertEquals(entries, manager.listBackedUp())
        val progress = mutableListOf<Pair<Int, Int>>()
        val restored = manager.restoreAll { d, t -> progress.add(d to t) }
        // Third entry has no blob, so its write fails and is not counted.
        assertEquals(2, restored)
        val base = File(ctx.getExternalFilesDir(null), "BackupRestore")
        assertEquals("abc", File(base, "Pictures/photo.jpg").readText())
        assertEquals("wxyz", File(base, "Music/song.mp3").readText())
        assertEquals(0 to 3, progress.first()); assertEquals(3 to 3, progress.last())
    }

    @Test fun failedRestoreLeavesNoPartialFile() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        val entries = listOf(
            FileEntry("missing", "gone.bin", "", "application/octet-stream", 1, 0L, "image"),
            FileEntry("corrupt", "bad.jpg", "Pictures/", "image/jpeg", 3, 100L, "image"),
        )
        repo.writeEncrypted("files/index.json", Json.encodeToString(FileIndex.serializer(), FileIndex(entries)).toByteArray())
        // Corrupt blob: valid framing is absent, so decrypt fails mid-restore.
        repo.backend.save(BackupRepository.filePath("corrupt"), byteArrayOf(2, 0, 0))
        assertEquals(0, manager.restoreAll())
        val base = File(ctx.getExternalFilesDir(null), "BackupRestore")
        assertFalse(File(base, "gone.bin").exists())
        assertFalse(File(base, "Pictures/bad.jpg").exists())
    }

    @Test fun restorePlacesRootLevelFileInsideRestoreDir() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        // MediaStore stores "/" as the relative path of a file at the volume
        // root. Concatenating it ("$relativePath$displayName") produced the
        // absolute child "/photo.jpg", which resolves outside BackupRestore/
        // and so never restored.
        val entry = FileEntry("root1", "photo.jpg", "/", "image/jpeg", 3, 100L, "image")
        repo.writeEncrypted("files/index.json", Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(entry))).toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("root1"), "abc".toByteArray())
        assertEquals(1, manager.restoreAll())
        val base = File(ctx.getExternalFilesDir(null), "BackupRestore")
        assertEquals("abc", File(base, "photo.jpg").readText())
    }

    @Test fun restoreSeparatesRelativePathWithoutTrailingSeparator() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        // A stored path without a trailing separator must still nest the file
        // under its directory instead of gluing ("Picturesphoto.jpg") at the
        // restore root while nevertheless being counted as restored.
        val entry = FileEntry("id9", "photo.jpg", "Pictures", "image/jpeg", 3, 100L, "image")
        repo.writeEncrypted("files/index.json", Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(entry))).toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("id9"), "abc".toByteArray())
        assertEquals(1, manager.restoreAll())
        val base = File(ctx.getExternalFilesDir(null), "BackupRestore")
        assertEquals("abc", File(base, "Pictures/photo.jpg").readText())
        assertFalse(File(base, "Picturesphoto.jpg").exists())
    }

    @Test fun restoreNeverEscapesRestoreDir() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        // Stored traversal segments must land inside BackupRestore/, never
        // outside it, whatever a stored entry contains.
        val entry = FileEntry("esc1", "../evil.jpg", "../outside/", "image/jpeg", 3, 100L, "image")
        repo.writeEncrypted("files/index.json", Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(entry))).toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("esc1"), "abc".toByteArray())
        assertEquals(1, manager.restoreAll())
        val base = File(ctx.getExternalFilesDir(null), "BackupRestore")
        assertEquals("abc", File(base, "outside/evil.jpg").readText())
        assertFalse(File(ctx.getExternalFilesDir(null), "evil.jpg").exists())
        assertFalse(File(ctx.getExternalFilesDir(null), "outside/evil.jpg").exists())
    }

    @Test fun fileEntryAndIndexSerialization() {
        val e = FileEntry("id", "n", "p/", "text/plain", 12L, 34L, "image")
        assertEquals(e, FileEntry(e.fileId, e.displayName, e.relativePath, e.mimeType, e.size, e.dateModified, e.mediaType))
        val json = Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(e)))
        assertEquals(listOf(e), Json.decodeFromString<FileIndex>(json).files)
        assertEquals(emptyList(), FileIndex().files)
        assertTrue(json.contains("\"fileId\":\"id\""))
    }

    @Test fun wrongKeyFailsLoudlyAndDoesNotWipeExistingManifest() = runBlocking<Unit> {
        val (repo, backend, manager) = setup()
        val entry = FileEntry("id1", "photo.jpg", "Pictures/", "image/jpeg", 3, 100L, "image")
        repo.writeEncrypted(
            "files/index.json",
            Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(entry))).toByteArray(),
        )
        val wrongKey = ByteArray(32) { (it + 99).toByte() }
        val wrongManager = FileBackupManager(ctx, BackupRepository(backend, Crypto(wrongKey)))

        // Both backup and restore must fail loudly on wrong recovery key rather than
        // overwriting files/index.json or reporting "0 restored".
        assertFailsWith<AEADBadTagException> { wrongManager.backupAll() }
        assertFailsWith<AEADBadTagException> { wrongManager.restoreAll() }
        assertEquals(listOf(entry), manager.listBackedUp())
    }

    @Test fun transientIndexReadErrorDoesNotWipeManifest() = runBlocking<Unit> {
        val (repo, inner, manager) = setup()
        val entry = FileEntry("id1", "photo.jpg", "Pictures/", "image/jpeg", 3, 100L, "image")
        repo.writeEncrypted(
            "files/index.json",
            Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(entry))).toByteArray(),
        )
        val flakyBackend = object : BackupBackend by inner {
            override suspend fun <T> read(path: String, reader: suspend (InputStream) -> T): T {
                if (path == "files/index.json") throw IOException("simulated read drop")
                return inner.read(path, reader)
            }
        }
        val flakyManager = FileBackupManager(ctx, BackupRepository(flakyBackend, Crypto(key)))
        assertFailsWith<IOException> { flakyManager.backupAll() }
        // Original manifest on the underlying backend must remain completely intact.
        assertEquals(listOf(entry), manager.listBackedUp())
    }

    @Test fun failedReRestorePreservesPreviouslyRestoredFile() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        val entry = FileEntry("id1", "keep.jpg", "Pictures/", "image/jpeg", 4, 100L, "image")
        repo.writeEncrypted(
            "files/index.json",
            Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(entry))).toByteArray(),
        )
        repo.writeEncrypted(BackupRepository.filePath("id1"), "good".toByteArray())
        assertEquals(1, manager.restoreAll())
        val base = File(ctx.getExternalFilesDir(null), "BackupRestore")
        val restoredFile = File(base, "Pictures/keep.jpg")
        assertEquals("good", restoredFile.readText())

        // Corrupt the remote blob and re-run restore: the already-restored good copy
        // must survive intact and no staging temp file may remain.
        repo.backend.save(BackupRepository.filePath("id1"), byteArrayOf(2, 0, 0))
        assertEquals(0, manager.restoreAll())
        assertEquals("good", restoredFile.readText())
        assertTrue(restoredFile.parentFile!!.listFiles().orEmpty().none { it.name.startsWith(".restore-") })
    }

    @Test fun restoreSanitizesBackslashesAndFallbackFileId() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        val entry = FileEntry("../evil-id", "..", "..\\win\\", "image/jpeg", 3, 100L, "image")
        repo.writeEncrypted(
            "files/index.json",
            Json.encodeToString(FileIndex.serializer(), FileIndex(listOf(entry))).toByteArray(),
        )
        repo.writeEncrypted(BackupRepository.filePath(entry.fileId), "ok!".toByteArray())
        assertEquals(1, manager.restoreAll())
        val base = File(ctx.getExternalFilesDir(null), "BackupRestore")
        assertEquals("ok!", File(base, "win/evil-id").readText())
        assertFalse(File(ctx.getExternalFilesDir(null), "evil-id").exists())
    }

    @Test fun restoreDoesNotDeleteDirectoryBlockingTargetAndRejectsNulAndPaddedDotDot() = runBlocking<Unit> {
        val (repo, _, manager) = setup()
        val base = File(ctx.getExternalFilesDir(null), "BackupRestore")
        val blockingDir = File(base, "DirBlock/photo.jpg").apply { mkdirs() }
        File(blockingDir, "keep.txt").writeText("preserve")

        val entries = listOf(
            FileEntry("dir1", "photo.jpg", "DirBlock/", "image/jpeg", 3, 100L, "image"),
            FileEntry("nul1", "bad\u0000name.jpg", " .. /SafeDir/", "image/jpeg", 3, 100L, "image"),
        )
        repo.writeEncrypted(
            "files/index.json",
            Json.encodeToString(FileIndex.serializer(), FileIndex(entries)).toByteArray(),
        )
        repo.writeEncrypted(BackupRepository.filePath("dir1"), "abc".toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("nul1"), "xyz".toByteArray())

        assertEquals(1, manager.restoreAll())
        assertTrue(blockingDir.isDirectory)
        assertEquals("preserve", File(blockingDir, "keep.txt").readText())
        assertEquals("xyz", File(base, "SafeDir/nul1").readText())
    }
}
