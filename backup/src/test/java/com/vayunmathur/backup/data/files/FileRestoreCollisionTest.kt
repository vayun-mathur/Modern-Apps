package com.vayunmathur.backup.data.files

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.backup.data.backend.BackupRepository
import com.vayunmathur.backup.data.backend.InMemoryBackend
import com.vayunmathur.backup.domain.crypto.Crypto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class FileRestoreCollisionTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val key = ByteArray(32) { (it + 2).toByte() }

    @Test fun restoreKeepsBothFilesThatSharePathAndDisplayName() = runBlocking<Unit> {
        val repo = BackupRepository(InMemoryBackend(), Crypto(key))
        val manager = FileBackupManager(ctx, repo)
        // A backup set holding two distinct backed-up files (distinct blobs)
        // that share a directory and a display name, e.g. same-named photos
        // from two storage volumes. Both must survive the restore.
        val entries = listOf(
            FileEntry("id1", "photo.jpg", "Pictures/", "image/jpeg", 3, 100L, "image"),
            FileEntry("id2", "photo.jpg", "Pictures/", "image/jpeg", 4, 200L, "image"),
        )
        repo.writeEncrypted(
            "files/index.json",
            Json.encodeToString(FileIndex.serializer(), FileIndex(entries)).toByteArray(),
        )
        repo.writeEncrypted(BackupRepository.filePath("id1"), "abc".toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("id2"), "wxyz".toByteArray())

        assertEquals(2, manager.restoreAll())

        val base = File(ctx.getExternalFilesDir(null), "BackupRestore/Pictures")
        val restored = base.listFiles().orEmpty().filter { it.isFile }
        assertEquals(2, restored.size)
        assertEquals(setOf("abc", "wxyz"), restored.map { it.readText() }.toSet())
        assertTrue(File(base, "photo.jpg").exists())
    }

    @Test fun restoreDisambiguatesCaseInsensitiveCollisions() = runBlocking<Unit> {
        val repo = BackupRepository(InMemoryBackend(), Crypto(key))
        val manager = FileBackupManager(ctx, repo)
        val entries = listOf(
            FileEntry("idA", "Photo.jpg", "CaseDir/", "image/jpeg", 3, 100L, "image"),
            FileEntry("idB", "photo.jpg", "CaseDir/", "image/jpeg", 4, 200L, "image"),
        )
        repo.writeEncrypted(
            "files/index.json",
            Json.encodeToString(FileIndex.serializer(), FileIndex(entries)).toByteArray(),
        )
        repo.writeEncrypted(BackupRepository.filePath("idA"), "AAA".toByteArray())
        repo.writeEncrypted(BackupRepository.filePath("idB"), "BBBB".toByteArray())

        assertEquals(2, manager.restoreAll())

        val base = File(ctx.getExternalFilesDir(null), "BackupRestore/CaseDir")
        val restored = base.listFiles().orEmpty().filter { it.isFile }
        assertEquals(2, restored.size)
        assertEquals(setOf("AAA", "BBBB"), restored.map { it.readText() }.toSet())
        // Both distinct file names must also differ case-insensitively.
        assertEquals(2, restored.map { it.name.lowercase(java.util.Locale.ROOT) }.toSet().size)
    }
}
