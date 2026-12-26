package com.vayunmathur.backup.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.data.BackupConfig
import com.vayunmathur.backup.data.backend.BackendFactory
import com.vayunmathur.backup.data.backend.BackupBackend
import com.vayunmathur.backup.data.backend.BackupRepository
import com.vayunmathur.backup.data.files.FileBackupManager
import com.vayunmathur.backup.data.files.FileEntry
import com.vayunmathur.backup.data.files.FileIndex
import com.vayunmathur.backup.domain.crypto.Bip39
import com.vayunmathur.backup.domain.crypto.Crypto
import com.vayunmathur.backup.platform.FileBackupWorker
import com.vayunmathur.backup.platform.crypto.KeyManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.util.Locale

/**
 * On-device integration tests exercising real AndroidKeyStore custody ([KeyManager]),
 * segmented AES-256-GCM encryption ([Crypto] + [BackupRepository]), [FileBackupManager]
 * restore/collision/traversal/wrong-key validation against external storage, [BackupConfig]
 * DataStore + [BackendFactory], and real WorkManager [FileBackupWorker] scheduling.
 */
@RunWith(AndroidJUnit4::class)
class BackupRestoreDeviceTest {
    private val harness = BackupTestHarness()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val testRoot get() = File(context.cacheDir, TEST_ROOT_DIR)
    private val restoreDir get() = File(requireNotNull(context.getExternalFilesDir(null)), RESTORE_DIR_NAME)

    @Before
    fun setUp() {
        cleanFixtures()
    }

    @After
    fun tearDown() {
        cleanFixtures()
    }

    private fun cleanFixtures() {
        testRoot.deleteRecursively()
        restoreDir.deleteRecursively()
        FileBackupWorker.cancel(context)
        runBlocking { BackupConfig(context).clear() }
        KeyManager(context).clear()
        context
            .getSharedPreferences(BackupTestHarness.KEY_PREFS_NAME, android.content.Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun fakeDestination_backupThenRestore_dataBack() =
        runBlocking {
            val root = File(testRoot, "repo-roundtrip").apply { mkdirs() }
            val key = ByteArray(KEY_SIZE_BYTES) { (it * 7 + 3).toByte() }
            val repo = BackupRepository(DirectoryBackend(root), Crypto(key))
            val kvPayload = "deterministic KV backup payload".toByteArray()
            val fullPayload = ByteArray(64 * 1024) { ((it * 31 + 17) and 0xFF).toByte() }
            val metaPayload = """{"v":2,"device":"Medium_Phone"}""".toByteArray()

            repo.writeEncrypted(BackupRepository.kvPath("com.example.app", "k1"), kvPayload)
            repo.writeEncrypted(BackupRepository.fullPath("com.example.full"), fullPayload)
            repo.writeEncrypted(BackupRepository.METADATA, metaPayload)

            // Blobs at rest must be ciphertext, never plaintext.
            val kvOnDisk = File(root, BackupRepository.kvPath("com.example.app", "k1"))
            assertFalse("backup blob must not be plaintext at rest", kvOnDisk.readBytes().contentEquals(kvPayload))

            // Restore decrypts byte-identically across KV, full, and metadata paths.
            assertArrayEquals(kvPayload, repo.readEncrypted(BackupRepository.kvPath("com.example.app", "k1")))
            assertArrayEquals(fullPayload, repo.readEncrypted(BackupRepository.fullPath("com.example.full")))
            assertArrayEquals(metaPayload, repo.readEncrypted(BackupRepository.METADATA))

            // Listing & delete reflect repository layout.
            assertTrue(repo.list(BackupRepository.KV_DIR).contains("com.example.app"))
            assertTrue(repo.exists(BackupRepository.fullPath("com.example.full")))
            repo.delete(BackupRepository.fullPath("com.example.full"))
            assertFalse(repo.exists(BackupRepository.fullPath("com.example.full")))

            // Tampered ciphertext must fail authentication on decrypt.
            val tampered = kvOnDisk.readBytes().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
            kvOnDisk.writeBytes(tampered)
            var tamperRejected = false
            try {
                repo.readEncrypted(BackupRepository.kvPath("com.example.app", "k1"))
            } catch (_: GeneralSecurityException) {
                tamperRejected = true
            }
            assertTrue("tampered ciphertext must throw GeneralSecurityException", tamperRejected)

            // Truncated v2 stream (missing terminator segment) must be rejected.
            val truncatedFile = File(root, BackupRepository.kvPath("com.example.app", "trunc"))
            truncatedFile.parentFile?.mkdirs()
            truncatedFile.writeBytes(byteArrayOf(Crypto.VERSION.toByte()))
            var truncationRejected = false
            try {
                repo.readEncrypted(BackupRepository.kvPath("com.example.app", "trunc"))
            } catch (_: IOException) {
                truncationRejected = true
            }
            assertTrue("truncated v2 stream must throw IOException", truncationRejected)
        }

    @Test
    fun keyManager_mnemonicRoundTrip_restoresSameKeyAndRejectsWrongMnemonic() =
        runBlocking {
            val root = File(testRoot, "keystore-roundtrip").apply { mkdirs() }
            val primaryWords = BackupTestHarness.VALID_MNEMONIC_PRIMARY.split(" ")
            val alternateWords =
                BackupTestHarness.VALID_MNEMONIC_MIXED_CASE
                    .trim()
                    .lowercase(Locale.ROOT)
                    .split(Regex("\\s+"))
            assertTrue(Bip39.isValid(primaryWords))
            assertTrue(Bip39.isValid(alternateWords))

            val km = KeyManager(context)
            assertFalse(km.hasMasterKey())

            // Device A: derive and store master key in AndroidKeyStore, then write encrypted blob.
            km.storeSeed(Bip39.mnemonicToSeed(primaryWords))
            assertTrue(km.hasMasterKey())
            val originalKey = km.getMasterKey()
            val payload = "encrypted under mnemonic A".toByteArray()
            BackupRepository(DirectoryBackend(root), Crypto(originalKey))
                .writeEncrypted(BackupRepository.kvPath("com.example.notes", "note1"), payload)

            // Simulate wipe / new device and restore from the SAME 12-word mnemonic.
            km.clear()
            assertFalse(km.hasMasterKey())
            km.storeSeed(Bip39.mnemonicToSeed(primaryWords))
            assertTrue(km.hasMasterKey())
            assertArrayEquals(originalKey, km.getMasterKey())
            val decrypted =
                BackupRepository(DirectoryBackend(root), Crypto(km.getMasterKey()))
                    .readEncrypted(BackupRepository.kvPath("com.example.notes", "note1"))
            assertArrayEquals(payload, decrypted)

            // Restoring from a DIFFERENT valid mnemonic must fail decryption cleanly.
            km.clear()
            km.storeSeed(Bip39.mnemonicToSeed(alternateWords))
            var wrongKeyRejected = false
            try {
                BackupRepository(DirectoryBackend(root), Crypto(km.getMasterKey()))
                    .readEncrypted(BackupRepository.kvPath("com.example.notes", "note1"))
            } catch (_: GeneralSecurityException) {
                wrongKeyRejected = true
            }
            assertTrue("wrong mnemonic must fail GCM authentication", wrongKeyRejected)
        }

    @Test
    fun fileBackupManager_restoreFlow_disambiguatesCollisionsBlocksTraversalAndRejectsWrongKey() =
        runBlocking {
            val root = File(testRoot, "file-restore").apply { mkdirs() }
            val primaryWords = BackupTestHarness.VALID_MNEMONIC_PRIMARY.split(" ")
            val wrongWords =
                BackupTestHarness.VALID_MNEMONIC_MIXED_CASE
                    .trim()
                    .lowercase(Locale.ROOT)
                    .split(Regex("\\s+"))
            val rightKey = KeyManager.deriveMasterKey(Bip39.mnemonicToSeed(primaryWords))
            val wrongKey = KeyManager.deriveMasterKey(Bip39.mnemonicToSeed(wrongWords))
            val backend = DirectoryBackend(root)
            val repo = BackupRepository(backend, Crypto(rightKey))

            val bytesOne = "first photo bytes".toByteArray()
            val bytesTwo = "second photo bytes with colliding case".toByteArray()
            val bytesTraversal = "confined traversal payload".toByteArray()
            val entries =
                listOf(
                    FileEntry(
                        fileId = "img_one",
                        displayName = "photo.jpg",
                        relativePath = "Pictures/Trips/",
                        mimeType = "image/jpeg",
                        size = bytesOne.size.toLong(),
                        dateModified = 1_700_000_000L,
                        mediaType = "image",
                    ),
                    FileEntry(
                        fileId = "img_two",
                        displayName = "PHOTO.JPG",
                        relativePath = "Pictures/Trips/",
                        mimeType = "image/jpeg",
                        size = bytesTwo.size.toLong(),
                        dateModified = 1_700_000_001L,
                        mediaType = "image",
                    ),
                    FileEntry(
                        fileId = "doc_escape",
                        displayName = "note.txt",
                        relativePath = "../../escape/",
                        mimeType = "text/plain",
                        size = bytesTraversal.size.toLong(),
                        dateModified = 1_700_000_002L,
                        mediaType = "image",
                    ),
                )
            repo.writeEncrypted(BackupRepository.filePath("img_one"), bytesOne)
            repo.writeEncrypted(BackupRepository.filePath("img_two"), bytesTwo)
            repo.writeEncrypted(BackupRepository.filePath("doc_escape"), bytesTraversal)
            repo.writeEncrypted(
                "${BackupRepository.FILES_DIR}/index.json",
                Json.encodeToString(FileIndex(entries)).toByteArray(),
            )

            val manager = FileBackupManager(context, repo)
            assertEquals(3, manager.listBackedUp().size)
            val restoredCount = manager.restoreAll()
            assertEquals(3, restoredCount)

            val restoredFirst = File(restoreDir, "Pictures/Trips/photo.jpg")
            val restoredSecond = File(restoreDir, "Pictures/Trips/PHOTO-img_two.JPG")
            val restoredConfined = File(restoreDir, "escape/note.txt")
            assertTrue("first file must restore to its relative path", restoredFirst.exists())
            assertTrue("case-colliding second file must be disambiguated", restoredSecond.exists())
            assertTrue(
                "traversal segments must be stripped and confined under BackupRestore",
                restoredConfined.exists(),
            )
            assertArrayEquals(bytesOne, restoredFirst.readBytes())
            assertArrayEquals(bytesTwo, restoredSecond.readBytes())
            assertArrayEquals(bytesTraversal, restoredConfined.readBytes())

            // Wrong recovery key must propagate failure rather than silently reporting 0 files.
            val wrongManager = FileBackupManager(context, BackupRepository(backend, Crypto(wrongKey)))
            var wrongKeyFailed = false
            try {
                wrongManager.restoreAll()
            } catch (_: GeneralSecurityException) {
                wrongKeyFailed = true
            }
            assertTrue("restore with wrong key must throw GeneralSecurityException", wrongKeyFailed)
        }

    @Test
    fun backupConfig_backendFactory_andFileBackupWorker_lifecycle() =
        runBlocking {
            val config = BackupConfig(context)
            val initial = config.settings.first()
            assertEquals(BackendType.NONE, initial.backendType)
            assertFalse(initial.isConfigured)
            assertNull(BackendFactory.create(context, initial))

            // SAF config + offline WorkManager schedule (NetworkType.NOT_REQUIRED).
            config.setSafBackend(BackupTestHarness.TEST_SAF_URI)
            config.setAppBackupEnabled(true)
            config.setFileBackupEnabled(true)
            config.setLastRun(BackupTestHarness.FIXED_LAST_RUN_MILLIS)
            val safSettings = config.settings.first()
            assertEquals(BackendType.SAF, safSettings.backendType)
            assertTrue(safSettings.isConfigured)
            assertTrue(safSettings.appBackupEnabled)
            assertTrue(safSettings.fileBackupEnabled)
            assertEquals(BackupTestHarness.FIXED_LAST_RUN_MILLIS, safSettings.lastRun)
            assertNotNull(BackendFactory.create(context, safSettings))

            FileBackupWorker.schedule(context, BackendType.SAF)
            harness.waitUntil(description = "SAF schedule enqueues FileBackupWorker with NOT_REQUIRED") {
                val safWork =
                    WorkManager
                        .getInstance(context)
                        .getWorkInfosForUniqueWork(FileBackupWorker.WORK_NAME)
                        .get()
                safWork.any {
                    (it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING) &&
                        it.constraints.requiredNetworkType == NetworkType.NOT_REQUIRED
                }
            }

            // WebDAV config updates WorkManager constraint to NetworkType.CONNECTED.
            config.setWebDavBackend(
                BackupTestHarness.TEST_WEBDAV_URL,
                BackupTestHarness.TEST_WEBDAV_USER,
                BackupTestHarness.TEST_WEBDAV_PASS,
            )
            val webdavSettings = config.settings.first()
            assertEquals(BackendType.WEBDAV, webdavSettings.backendType)
            assertNotNull(BackendFactory.create(context, webdavSettings))

            FileBackupWorker.schedule(context, BackendType.WEBDAV)
            harness.waitUntil(description = "WebDAV schedule updates FileBackupWorker to CONNECTED") {
                val webdavWork =
                    WorkManager
                        .getInstance(context)
                        .getWorkInfosForUniqueWork(FileBackupWorker.WORK_NAME)
                        .get()
                webdavWork.any {
                    (it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING) &&
                        it.constraints.requiredNetworkType == NetworkType.CONNECTED
                }
            }

            // Cancelling removes active periodic work; clearing resets all BackupConfig fields.
            FileBackupWorker.cancel(context)
            harness.waitUntil(description = "FileBackupWorker cancelled") {
                val cancelledWork =
                    WorkManager
                        .getInstance(context)
                        .getWorkInfosForUniqueWork(FileBackupWorker.WORK_NAME)
                        .get()
                cancelledWork.none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
            }

            config.clear()
            val cleared = config.settings.first()
            assertEquals(BackendType.NONE, cleared.backendType)
            assertFalse(cleared.isConfigured)
            assertEquals(0L, cleared.lastRun)
        }

    /** Minimal directory backend mirroring [BackupBackend]'s contract for on-device integration tests. */
    private class DirectoryBackend(
        private val root: File,
    ) : BackupBackend {
        override val displayName: String get() = root.name

        override suspend fun ensureDir(path: String) {
            File(root, path).mkdirs()
        }

        override suspend fun write(
            path: String,
            writer: suspend (OutputStream) -> Unit,
        ) {
            val file = File(root, path).apply { parentFile?.mkdirs() }
            file.outputStream().use { writer(it) }
        }

        override suspend fun <T> read(
            path: String,
            reader: suspend (InputStream) -> T,
        ): T = File(root, path).inputStream().use { reader(it) }

        override suspend fun list(dir: String): List<String> = File(root, dir).list()?.sorted() ?: emptyList()

        override suspend fun delete(path: String) {
            File(root, path).deleteRecursively()
        }

        override suspend fun exists(path: String): Boolean = File(root, path).exists()
    }

    private companion object {
        const val TEST_ROOT_DIR = "e2e-backup-device-fixtures"
        const val RESTORE_DIR_NAME = "BackupRestore"
        const val KEY_SIZE_BYTES = 32
    }
}
