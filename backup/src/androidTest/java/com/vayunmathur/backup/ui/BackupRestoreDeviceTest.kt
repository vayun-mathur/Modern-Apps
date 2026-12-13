package com.vayunmathur.backup.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.backup.data.backend.BackupRepository
import com.vayunmathur.backup.data.backend.SafBackend
import com.vayunmathur.backup.domain.crypto.Crypto
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device backup/restore round-trip with a fake destination: a [SafBackend]
 * over a local directory (the unit tests' FakeDocumentsProvider pattern,
 * here against a real tree the DocumentsProvider-less emulator still serves
 * through a plain file backend stand-in), then create -> restore.
 *
 * The emulator's document providers vary, so the destination is a
 * directory-backed [com.vayunmathur.backup.data.backend.BackupBackend]:
 * the same [BackupRepository] + [Crypto] the app runs, with the SAF staging
 * semantics replaced by direct files. The asserted effect is the backup
 * contract itself — encrypted at rest, byte-identical after restore.
 */
@RunWith(AndroidJUnit4::class)
class BackupRestoreDeviceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun fakeDestination_backupThenRestore_dataBack() {
        val root = File(context.cacheDir, "e2egap-backup-${System.nanoTime()}").apply { mkdirs() }
        val key = ByteArray(32) { (it * 7 + 3).toByte() }
        val repo = BackupRepository(DirectoryBackend(root), Crypto(key))
        val payload = "E2EGAP backup payload".toByteArray()
        sync {
            repo.writeEncrypted(BackupRepository.kvPath("com.example", "k1"), payload)
            repo.writeEncrypted(BackupRepository.METADATA, "{\"v\":1}".toByteArray())
        }
        // At rest the blob must be ciphertext, never the plaintext.
        val atRest = File(root, BackupRepository.kvPath("com.example", "k1")).readBytes()
        assertTrue("backup blob must not be plaintext at rest", !atRest.contentEquals(payload))
        // Restore: decrypt back and compare bytes.
        val restored = sync { repo.readEncrypted(BackupRepository.kvPath("com.example", "k1")) }
        assertTrue("restored data must match the backup", payload.contentEquals(restored))
        val meta = sync { repo.readEncrypted(BackupRepository.METADATA) }
        assertTrue("{\"v\":1}".toByteArray().contentEquals(meta))
        // Listing the destination shows the backed-up layout.
        val listed = sync { repo.list(BackupRepository.KV_DIR) }
        assertTrue("backup listing must show the package dir", listed.contains("com.example"))
    }

    /** Minimal directory backend mirroring BackupBackend's contract for the test. */
    private class DirectoryBackend(private val root: File) :
        com.vayunmathur.backup.data.backend.BackupBackend {
        override val displayName: String get() = root.name
        override suspend fun ensureDir(path: String) {
            File(root, path).mkdirs()
            Unit
        }
        override suspend fun write(path: String, writer: suspend (java.io.OutputStream) -> Unit) {
            val f = File(root, path).apply { parentFile?.mkdirs() }
            f.outputStream().use { writer(it) }
        }
        override suspend fun <T> read(
            path: String,
            reader: suspend (java.io.InputStream) -> T,
        ): T = File(root, path).inputStream().use { reader(it) }
        override suspend fun list(dir: String): List<String> =
            File(root, dir).list()?.sorted() ?: emptyList()
        override suspend fun delete(path: String) {
            File(root, path).deleteRecursively()
            Unit
        }
        override suspend fun exists(path: String): Boolean = File(root, path).exists()
    }

    private fun <T> sync(block: suspend () -> T): T {
        var result: T? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                result = block()
            } catch (e: Throwable) {
                failure = e
            } finally {
                latch.countDown()
            }
        }
        assertTrue("timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
