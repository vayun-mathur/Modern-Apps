package com.vayunmathur.backup.service

import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.BackupTransport
import android.app.backup.RestoreDescription
import android.content.Context
import android.content.pm.PackageInfo
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.backup.DocsContentResolverShadow
import com.vayunmathur.backup.FakeDocumentsProvider
import com.vayunmathur.backup.data.BackupConfig
import com.vayunmathur.backup.domain.crypto.Bip39
import com.vayunmathur.backup.platform.crypto.KeyManager
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(shadows = [DocsContentResolverShadow::class, com.vayunmathur.backup.ShadowBackupDataInput::class, com.vayunmathur.backup.ShadowBackupDataOutput::class])
class TransportWithRepoTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var transport: ConfigurableBackupTransport

    @Before fun setUp() = runBlocking<Unit> {
        FakeAndroidKeyStore.install(); FakeAndroidKeyStore.clear()
        ctx.getSharedPreferences("backup_secure_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val root = File(ctx.cacheDir, "transport-saf-${System.nanoTime()}").apply { mkdirs() }
        FakeDocumentsProvider.rootDir = root
        val provider = FakeDocumentsProvider()
        provider.attachInfo(ctx, android.content.pm.ProviderInfo().apply {
            authority = FakeDocumentsProvider.AUTHORITY; exported = true; grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        })
        try {
            val m = Class.forName("org.robolectric.shadows.ShadowContentResolver")
                .getMethod("registerProviderInternal", String::class.java, android.content.ContentProvider::class.java)
            m.invoke(null, FakeDocumentsProvider.AUTHORITY, provider)
        } catch (ignored: Exception) {
            val shadow = Shadows.shadowOf(ctx.contentResolver)
            shadow.javaClass.methods.first { it.name.contains("registerProvider") }
                .invoke(shadow, FakeDocumentsProvider.AUTHORITY, provider)
        }
        FakeDocumentsProvider.instance = provider
        val config = BackupConfig(ctx); config.clear()
        runCatching { KeyManager(ctx).clear() }
        KeyManager(ctx).storeSeed(Bip39.mnemonicToSeed(Bip39.generate()))
        val treeUri = DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, FakeDocumentsProvider.ROOT_ID)
        config.setSafBackend(treeUri.toString())
        config.setAppBackupEnabled(true)
        transport = ConfigurableBackupTransport(ctx)
    }

    private fun pkg(name: String) = PackageInfo().apply { packageName = name }

    private fun dataOutput(fd: java.io.FileDescriptor): BackupDataOutput =
        BackupDataOutput::class.java.getDeclaredConstructor(java.io.FileDescriptor::class.java)
            .apply { isAccessible = true }.newInstance(fd)

    private fun dataInput(fd: java.io.FileDescriptor): BackupDataInput =
        BackupDataInput::class.java.getDeclaredConstructor(java.io.FileDescriptor::class.java)
            .apply { isAccessible = true }.newInstance(fd)

    private fun kvBackup(pkgName: String, entities: Map<String, ByteArray?>, flags: Int = 0): Int {
        val pipe = ParcelFileDescriptor.createPipe()
        val writer = dataOutput(pipe[1].fileDescriptor)
        for ((k, v) in entities) {
            if (v == null) { writer.writeEntityHeader(k, -1) }
            else { writer.writeEntityHeader(k, v.size); writer.writeEntityData(v, v.size) }
        }
        pipe[1].close()
        val result = if (flags == 0) transport.performBackup(pkg(pkgName), pipe[0])
            else transport.performBackup(pkg(pkgName), pipe[0], flags)
        pipe[0].close()
        return result
    }

    @Test fun truncatedKvEntityIsRejectedAndNotStored() {
        // Header promises 10 bytes but the stream ends after 3: the entity
        // must not be stored zero-padded as if it were complete.
        val pipe = ParcelFileDescriptor.createPipe()
        val raw = java.io.DataOutputStream(java.io.FileOutputStream(pipe[1].fileDescriptor))
        val kb = "k1".toByteArray()
        raw.writeInt(kb.size); raw.writeInt(10); raw.write(kb); raw.write("abc".toByteArray()); raw.flush()
        pipe[1].close()
        assertEquals(BackupTransport.TRANSPORT_ERROR, transport.performBackup(pkg("com.example.app"), pipe[0]))
        pipe[0].close()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.example.app"))))
        assertEquals(RestoreDescription.NO_MORE_PACKAGES, transport.nextRestorePackage())
        transport.finishRestore()
    }

    @Test fun shortFullBackupStreamIsAnError() {
        val pipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.performFullBackup(pkg("com.example.app"), pipe[0]))
        val out = android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        out.write("abc".toByteArray()); out.flush(); out.close()
        // Only 3 of the promised 10 bytes ever arrive.
        assertEquals(BackupTransport.TRANSPORT_ERROR, transport.sendBackupData(10))
        transport.cancelFullBackup()
        pipe[0].close()
    }

    @Test fun disabledAppBackupDoesNotStoreNewKvOrFullData() {
        runBlocking { BackupConfig(ctx).setAppBackupEnabled(false) }
        assertEquals(
            BackupTransport.TRANSPORT_NOT_INITIALIZED,
            kvBackup("com.example.app", mapOf("k1" to "v1".toByteArray())),
        )
        val fullPipe = ParcelFileDescriptor.createPipe()
        assertEquals(
            BackupTransport.TRANSPORT_NOT_INITIALIZED,
            transport.performFullBackup(pkg("com.example.app"), fullPipe[0]),
        )
        fullPipe[0].close(); fullPipe[1].close()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.example.app"))))
        assertEquals(RestoreDescription.NO_MORE_PACKAGES, transport.nextRestorePackage())
        transport.finishRestore()
    }

    @Test fun disabledAppBackupPreservesAndRestoresExistingData() {
        assertEquals(
            BackupTransport.TRANSPORT_OK,
            kvBackup("com.example.app", mapOf("k1" to "v1".toByteArray())),
        )
        runBlocking { BackupConfig(ctx).setAppBackupEnabled(false) }
        // Neither a fresh backup pass nor a device init may touch the set
        // the user already has while app-data backup is switched off.
        assertEquals(BackupTransport.TRANSPORT_NOT_INITIALIZED, transport.initializeDevice())
        assertEquals(
            BackupTransport.TRANSPORT_NOT_INITIALIZED,
            kvBackup("com.example.app", mapOf("k2" to "v2".toByteArray())),
        )
        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.example.app"))))
        val desc = assertNotNull(transport.nextRestorePackage())
        assertEquals("com.example.app", desc.packageName)
        assertEquals(RestoreDescription.TYPE_KEY_VALUE, desc.dataType)
        val pipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.getRestoreData(pipe[1]))
        pipe[1].close()
        val reader = dataInput(pipe[0].fileDescriptor)
        val restored = mutableMapOf<String, String>()
        while (reader.readNextHeader()) {
            val size = reader.dataSize
            val data = ByteArray(size); var off = 0
            while (off < size) { val n = reader.readEntityData(data, off, size - off); check(n > 0) { "short entity data" }; off += n }
            restored[reader.key] = data.decodeToString()
        }
        pipe[0].close()
        assertEquals(mapOf("k1" to "v1"), restored)
        assertEquals(RestoreDescription.NO_MORE_PACKAGES, transport.nextRestorePackage())
        transport.finishRestore()
    }

    @Test fun kvAndFullBackupRestoreCycle() {
        assertEquals(BackupTransport.TRANSPORT_OK, transport.initializeDevice())
        assertTrue(transport.currentDestinationString().isNotEmpty())

        // KV backup with two entities.
        assertEquals(BackupTransport.TRANSPORT_OK, kvBackup("com.example.app", mapOf("k1" to "v1".toByteArray(), "k2" to "value2".toByteArray())))
        // Incremental delete of k1.
        assertEquals(BackupTransport.TRANSPORT_OK, kvBackup("com.example.app", mapOf("k1" to null)))
        // Non-incremental pass replaces the set.
        assertEquals(BackupTransport.TRANSPORT_OK, kvBackup("com.example.app", mapOf("only" to "one".toByteArray()), BackupTransport.FLAG_NON_INCREMENTAL))

        // Restore KV.
        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.example.app"), pkg("com.absent"))))
        val desc = assertNotNull(transport.nextRestorePackage())
        assertEquals("com.example.app", desc.packageName)
        assertEquals(RestoreDescription.TYPE_KEY_VALUE, desc.dataType)
        val pipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.getRestoreData(pipe[1]))
        pipe[1].close()
        val reader = dataInput(pipe[0].fileDescriptor)
        val restored = mutableMapOf<String, String>()
        while (reader.readNextHeader()) {
            val size = reader.dataSize
            val data = ByteArray(size); var off = 0
            while (off < size) { val n = reader.readEntityData(data, off, size - off); check(n > 0) { "short entity data" }; off += n }
            restored[reader.key] = data.decodeToString()
        }
        pipe[0].close()
        assertEquals(mapOf("only" to "one"), restored)
        assertEquals(RestoreDescription.NO_MORE_PACKAGES, transport.nextRestorePackage())
        transport.finishRestore()

        // Full backup: stream bytes through sendBackupData, then finish.
        assertEquals(BackupTransport.TRANSPORT_OK, transport.clearBackupData(pkg("com.example.app")))
        val fullPipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.performFullBackup(pkg("com.example.app"), fullPipe[0]))
        val payload = "full-tar-payload".toByteArray()
        val out = android.os.ParcelFileDescriptor.AutoCloseOutputStream(fullPipe[1])
        out.write(payload); out.flush()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.sendBackupData(payload.size))
        assertEquals(BackupTransport.TRANSPORT_OK, transport.finishBackup())
        // finishBackup again with nothing pending is OK.
        assertEquals(BackupTransport.TRANSPORT_OK, transport.finishBackup())

        // Full restore.
        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.example.app"))))
        val fdesc = assertNotNull(transport.nextRestorePackage())
        assertEquals(RestoreDescription.TYPE_FULL_STREAM, fdesc.dataType)
        val restorePipe = ParcelFileDescriptor.createPipe()
        val n = transport.getNextFullRestoreDataChunk(restorePipe[1])
        assertEquals(payload.size, n)
        val got = ByteArray(n)
        val input = android.os.ParcelFileDescriptor.AutoCloseInputStream(restorePipe[0])
        var read = 0; while (read < n) { val r = input.read(got, read, n - read); check(r >= 0) { "short full-restore stream" }; read += r }
        assertEquals("full-tar-payload", got.decodeToString())
        assertEquals(BackupTransport.NO_MORE_DATA, transport.getNextFullRestoreDataChunk(restorePipe[1]))
        assertEquals(BackupTransport.TRANSPORT_OK, transport.abortFullRestore())
        transport.finishRestore()

        // Cancel a fresh full backup, then wipe everything.
        val cancelPipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.performFullBackup(pkg("com.example.app"), cancelPipe[0], 0))
        transport.cancelFullBackup()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.initializeDevice())
        assertEquals(BackupTransport.TRANSPORT_OK, transport.clearBackupData(pkg("com.example.app")))
    }

    @Test fun multiChunkFullRestoreWritesToEachCallsSocket() {
        // 80 KiB spans three 32 KiB chunks; each getNextFullRestoreDataChunk call
        // receives a fresh pipe (modeling Binder duplicating the socket PFD per IPC).
        val payload = ByteArray(80 * 1024) { (it * 17 + 3).toByte() }
        val backupPipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.performFullBackup(pkg("com.big.app"), backupPipe[0]))
        ParcelFileDescriptor.AutoCloseOutputStream(backupPipe[1]).use { out ->
            out.write(payload)
            out.flush()
        }
        assertEquals(BackupTransport.TRANSPORT_OK, transport.sendBackupData(payload.size))
        assertEquals(BackupTransport.TRANSPORT_OK, transport.finishBackup())

        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.big.app"))))
        val desc = assertNotNull(transport.nextRestorePackage())
        assertEquals(RestoreDescription.TYPE_FULL_STREAM, desc.dataType)
        val restored = ByteArrayOutputStream()
        var chunks = 0
        while (true) {
            val chunkPipe = ParcelFileDescriptor.createPipe()
            val n = transport.getNextFullRestoreDataChunk(chunkPipe[1])
            if (n == BackupTransport.NO_MORE_DATA) {
                chunkPipe[0].close()
                break
            }
            assertTrue(n > 0, "expected positive chunk size, got $n")
            val buf = ByteArray(n)
            ParcelFileDescriptor.AutoCloseInputStream(chunkPipe[0]).use { inp ->
                var off = 0
                while (off < n) {
                    val r = inp.read(buf, off, n - off)
                    check(r >= 0) { "short chunk pipe read" }
                    off += r
                }
            }
            restored.write(buf)
            chunks++
        }
        assertEquals(3, chunks)
        assertContentEquals(payload, restored.toByteArray())
        transport.finishRestore()
    }

    @Test fun failedSendBackupDataBlocksFinishBackupFromStoringTruncatedTar() {
        val pipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.performFullBackup(pkg("com.short.app"), pipe[0]))
        ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use {
            it.write("abc".toByteArray())
            it.flush()
        }
        assertEquals(BackupTransport.TRANSPORT_ERROR, transport.sendBackupData(10))
        // Even if the framework calls finishBackup() instead of cancelFullBackup(),
        // it must fail and must not upload the truncated temp file.
        assertEquals(BackupTransport.TRANSPORT_ERROR, transport.finishBackup())
        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.short.app"))))
        assertEquals(RestoreDescription.NO_MORE_PACKAGES, transport.nextRestorePackage())
        transport.finishRestore()
    }

    @Test fun truncatedNonIncrementalKvPreservesExistingBackup() {
        assertEquals(BackupTransport.TRANSPORT_OK, kvBackup("com.keep.app", mapOf("k1" to "original".toByteArray())))

        val pipe = ParcelFileDescriptor.createPipe()
        val raw = java.io.DataOutputStream(java.io.FileOutputStream(pipe[1].fileDescriptor))
        val kb = "k2".toByteArray()
        raw.writeInt(kb.size)
        raw.writeInt(20)
        raw.write(kb)
        raw.write("cut".toByteArray())
        raw.flush()
        pipe[1].close()
        assertEquals(
            BackupTransport.TRANSPORT_ERROR,
            transport.performBackup(pkg("com.keep.app"), pipe[0], BackupTransport.FLAG_NON_INCREMENTAL),
        )
        pipe[0].close()

        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.keep.app"))))
        val desc = assertNotNull(transport.nextRestorePackage())
        assertEquals(RestoreDescription.TYPE_KEY_VALUE, desc.dataType)
        val restorePipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.getRestoreData(restorePipe[1]))
        restorePipe[1].close()
        val reader = dataInput(restorePipe[0].fileDescriptor)
        assertTrue(reader.readNextHeader())
        assertEquals("k1", reader.key)
        val bytes = ByteArray(reader.dataSize)
        assertEquals(bytes.size, reader.readEntityData(bytes, 0, bytes.size))
        assertEquals("original", bytes.decodeToString())
        restorePipe[0].close()
        transport.finishRestore()
    }

    @Test fun switchingFromKvToFullReplacesStaleKvBackup() {
        assertEquals(BackupTransport.TRANSPORT_OK, kvBackup("com.migrate.app", mapOf("old" to "kv".toByteArray())))
        val pipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.performFullBackup(pkg("com.migrate.app"), pipe[0]))
        ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use {
            it.write("new-full-data".toByteArray())
            it.flush()
        }
        assertEquals(BackupTransport.TRANSPORT_OK, transport.sendBackupData("new-full-data".length))
        assertEquals(BackupTransport.TRANSPORT_OK, transport.finishBackup())

        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.migrate.app"))))
        val desc = assertNotNull(transport.nextRestorePackage())
        assertEquals(RestoreDescription.TYPE_FULL_STREAM, desc.dataType)
        transport.finishRestore()
    }

    @Test fun fullRestoreDecryptFailureCleansUpTempFile() {
        val fullBlob = File(FakeDocumentsProvider.rootDir, "full/com.corrupt.app")
        fullBlob.parentFile?.mkdirs()
        fullBlob.writeBytes(byteArrayOf(2, 0, 0, 0, 1))

        val beforeTemps = ctx.cacheDir.listFiles { _, name -> name.startsWith("full-restore") }.orEmpty().toSet()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.corrupt.app"))))
        val desc = assertNotNull(transport.nextRestorePackage())
        assertEquals(RestoreDescription.TYPE_FULL_STREAM, desc.dataType)
        val restorePipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_ERROR, transport.getNextFullRestoreDataChunk(restorePipe[1]))
        restorePipe[0].close()
        val afterTemps = ctx.cacheDir.listFiles { _, name -> name.startsWith("full-restore") }.orEmpty().toSet()
        assertEquals(beforeTemps, afterTemps)
        transport.finishRestore()
    }

    @Test fun incrementalPassWithoutExistingDataRequestsNonIncrementalAndDataNotChangedPreservesBackup() {
        val pipe = ParcelFileDescriptor.createPipe()
        pipe[1].close()
        assertEquals(
            BackupTransport.TRANSPORT_NON_INCREMENTAL_BACKUP_REQUIRED,
            transport.performBackup(pkg("com.fresh.app"), pipe[0], BackupTransport.FLAG_INCREMENTAL),
        )
        pipe[0].close()

        // Seed a full backup, then pass FLAG_DATA_NOT_CHANGED: must not wipe it.
        val fullPipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.performFullBackup(pkg("com.fresh.app"), fullPipe[0]))
        ParcelFileDescriptor.AutoCloseOutputStream(fullPipe[1]).use { it.write("keep-full".toByteArray()); it.flush() }
        assertEquals(BackupTransport.TRANSPORT_OK, transport.sendBackupData("keep-full".length))
        assertEquals(BackupTransport.TRANSPORT_OK, transport.finishBackup())

        val unchangedPipe = ParcelFileDescriptor.createPipe()
        unchangedPipe[1].close()
        assertEquals(
            BackupTransport.TRANSPORT_OK,
            transport.performBackup(pkg("com.fresh.app"), unchangedPipe[0], BackupTransport.FLAG_DATA_NOT_CHANGED),
        )
        unchangedPipe[0].close()

        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.fresh.app"))))
        val desc = assertNotNull(transport.nextRestorePackage())
        assertEquals(RestoreDescription.TYPE_FULL_STREAM, desc.dataType)
        transport.finishRestore()
    }

    @Test fun fullRestoreDoesNotReplayAfterEofOrAbortAndCleansUpOnNextPackage() {
        val payload = ByteArray(40 * 1024) { (it * 5).toByte() }
        val backupPipe = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.TRANSPORT_OK, transport.performFullBackup(pkg("com.full.one"), backupPipe[0]))
        ParcelFileDescriptor.AutoCloseOutputStream(backupPipe[1]).use { it.write(payload); it.flush() }
        assertEquals(BackupTransport.TRANSPORT_OK, transport.sendBackupData(payload.size))
        assertEquals(BackupTransport.TRANSPORT_OK, transport.finishBackup())
        assertEquals(BackupTransport.TRANSPORT_OK, kvBackup("com.kv.two", mapOf("k" to "v".toByteArray())))

        // Drain full restore to EOF, then verify a repeated call still returns NO_MORE_DATA.
        assertEquals(BackupTransport.TRANSPORT_OK, transport.startRestore(1L, arrayOf(pkg("com.full.one"))))
        assertEquals(RestoreDescription.TYPE_FULL_STREAM, assertNotNull(transport.nextRestorePackage()).dataType)
        while (true) {
            val p = ParcelFileDescriptor.createPipe()
            val n = transport.getNextFullRestoreDataChunk(p[1])
            p[0].close()
            if (n == BackupTransport.NO_MORE_DATA) break
            assertTrue(n > 0)
        }
        val extra = ParcelFileDescriptor.createPipe()
        assertEquals(BackupTransport.NO_MORE_DATA, transport.getNextFullRestoreDataChunk(extra[1]))
        extra[0].close()
        transport.finishRestore()

        // Start full restore (1 chunk only), then advance to a KV package: temp file must be cleaned.
        val beforeTemps = ctx.cacheDir.listFiles { _, name -> name.startsWith("full-restore") }.orEmpty().toSet()
        assertEquals(
            BackupTransport.TRANSPORT_OK,
            transport.startRestore(1L, arrayOf(pkg("com.full.one"), pkg("com.kv.two"))),
        )
        assertEquals(RestoreDescription.TYPE_FULL_STREAM, assertNotNull(transport.nextRestorePackage()).dataType)
        val firstChunk = ParcelFileDescriptor.createPipe()
        assertTrue(transport.getNextFullRestoreDataChunk(firstChunk[1]) > 0)
        firstChunk[0].close()
        assertEquals(RestoreDescription.TYPE_KEY_VALUE, assertNotNull(transport.nextRestorePackage()).dataType)
        val afterAdvanceTemps = ctx.cacheDir.listFiles { _, name -> name.startsWith("full-restore") }.orEmpty().toSet()
        assertEquals(beforeTemps, afterAdvanceTemps)
        transport.finishRestore()
    }

    @Test fun rejectsInvalidPackageNameWithTraversal() {
        val pipe = ParcelFileDescriptor.createPipe()
        pipe[1].close()
        assertEquals(BackupTransport.TRANSPORT_ERROR, transport.performBackup(pkg("../evil"), pipe[0]))
        pipe[0].close()
    }
}
