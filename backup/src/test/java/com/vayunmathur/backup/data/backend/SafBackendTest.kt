package com.vayunmathur.backup.data.backend

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.backup.FakeDocumentsProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(shadows = [com.vayunmathur.backup.DocsContentResolverShadow::class])
class SafBackendTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var backend: SafBackend
    private lateinit var root: File

    @Before fun setUp() {
        FakeDocumentsProvider.failRename = false
        root = File(ctx.cacheDir, "saf-${System.nanoTime()}").apply { mkdirs() }
        FakeDocumentsProvider.rootDir = root
        val provider = FakeDocumentsProvider()
        provider.attachInfo(ctx, android.content.pm.ProviderInfo().apply {
            authority = FakeDocumentsProvider.AUTHORITY; exported = true; grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        })
        registerProvider(provider)
        val treeUri = DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, FakeDocumentsProvider.ROOT_ID)
        backend = SafBackend(ctx, treeUri)
    }

    private fun registerProvider(provider: FakeDocumentsProvider) {
        try {
            val m = Class.forName("org.robolectric.shadows.ShadowContentResolver")
                .getMethod("registerProviderInternal", String::class.java, android.content.ContentProvider::class.java)
            m.invoke(null, FakeDocumentsProvider.AUTHORITY, provider)
        } catch (e: Exception) {
            // Fallback: ContentProviderMap via shadow instance
            val shadow = Shadows.shadowOf(ctx.contentResolver)
            val m = shadow.javaClass.methods.firstOrNull { it.name.contains("registerProvider") }
            if (m != null) {
                val params = m.parameterTypes
                when {
                    params.size == 2 -> m.invoke(shadow, FakeDocumentsProvider.AUTHORITY, provider)
                    else -> throw e
                }
            } else throw e
        }
    }

    @Test fun writeReadListExistsDeleteRoundTrip() = runBlocking<Unit> {
        assertTrue(backend.displayName.isNotEmpty())
        backend.ensureDir("kv/com.example")
        backend.ensureDir("kv/com.example") // idempotent
        assertTrue(backend.exists("kv/com.example"))
        backend.save("kv/com.example/k1", "value1".toByteArray())
        backend.save("kv/com.example/k2", byteArrayOf(0, 1, 2))
        assertTrue(backend.exists("kv/com.example/k1"))
        assertFalse(backend.exists("kv/com.example/nope"))
        assertContentEquals("value1".toByteArray(), backend.load("kv/com.example/k1"))
        assertEquals(listOf("k1", "k2"), backend.list("kv/com.example"))
        assertEquals(emptyList(), backend.list("no/such/dir"))
        // Overwrite
        backend.save("kv/com.example/k1", "changed".toByteArray())
        assertEquals("changed", backend.load("kv/com.example/k1").decodeToString())
        // Root file + nested creation via write
        backend.write("full/pkg.tar") { it.write("tar".toByteArray()) }
        assertEquals("tar", backend.read("full/pkg.tar") { it.readBytes().decodeToString() })
        backend.delete("kv/com.example/k1")
        assertFalse(backend.exists("kv/com.example/k1"))
        backend.delete("kv/com.example/k1") // no-op
        backend.delete("missing/deep/file") // no-op parent missing
        assertFailsWith<FileNotFoundException> { backend.load("kv/com.example/k1") }
        assertTrue(backend.exists(""))
        // Verify on-disk layout
        assertTrue(File(root, "kv/com.example/k2").isFile)
        assertEquals(3, File(root, "kv/com.example/k2").length().toInt())
    }

    @Test fun failedOverwritePreservesPreviousBlob() = runBlocking<Unit> {
        backend.save("files/abc", "previous-good-blob".toByteArray())
        // A writer that emits partial bytes then fails (a media stream dying
        // during encryption, a full disk) must not truncate the blob the
        // manifest still points at.
        assertFailsWith<java.io.IOException> {
            backend.write("files/abc") {
                it.write("partial".toByteArray())
                throw java.io.IOException("simulated mid-write failure")
            }
        }
        assertEquals("previous-good-blob", backend.load("files/abc").decodeToString())
        assertEquals(listOf("abc"), backend.list("files"))
        assertFalse(File(root, "files/.tmp-abc").exists())
    }

    @Test fun failedFirstWriteLeavesNoBlobOrStaging() = runBlocking<Unit> {
        assertFailsWith<java.io.IOException> {
            backend.write("files/new") {
                it.write("partial".toByteArray())
                throw java.io.IOException("simulated mid-write failure")
            }
        }
        assertFalse(backend.exists("files/new"))
        assertEquals(emptyList(), backend.list("files"))
        assertFalse(File(root, "files/.tmp-new").exists())
    }

    @Test fun ensureDirBlockedByFile() = runBlocking<Unit> {
        backend.save("blocker", "x".toByteArray())
        assertFailsWith<Exception> { backend.ensureDir("blocker/sub") }
        assertFailsWith<Exception> { backend.save("blocker/sub", "y".toByteArray()) }
    }

    @Test fun displayNameFromUri() {
        val uri = Uri.parse("content://com.example/tree/primary%3AMyFolder")
        // SafBackend needs DocumentsContract tree handling only for ops; displayName uses lastPathSegment.
        val b = SafBackend(ctx, DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, "root"))
        assertTrue(b.displayName.isNotEmpty())
        assertEquals("root", b.displayName)
    }

    @Test fun concurrentWritesUseDistinctStagingFilesAndLeaveNoTempFiles() = runBlocking<Unit> {
        backend.ensureDir("files")
        val jobs = (1..4).map { idx ->
            async {
                backend.save("files/shared", "payload-$idx".toByteArray())
            }
        }
        jobs.awaitAll()
        val finalText = backend.load("files/shared").decodeToString()
        assertTrue(finalText in setOf("payload-1", "payload-2", "payload-3", "payload-4"))
        assertEquals(listOf("shared"), backend.list("files"))
        assertTrue(File(root, "files").listFiles().orEmpty().none { it.name.startsWith(".tmp-") })
    }

    @Test fun emptyPathHandledCleanly() = runBlocking<Unit> {
        assertFailsWith<IOException> { backend.save("", "x".toByteArray()) }
        assertFailsWith<FileNotFoundException> { backend.load("") }
        backend.delete("")
    }

    @Test fun rejectsPathTraversalSegments() = runBlocking<Unit> {
        assertFailsWith<IOException> { backend.save("../escape", "x".toByteArray()) }
        assertFailsWith<IOException> { backend.save("files/../escape", "x".toByteArray()) }
        assertFailsWith<IOException> { backend.load("files/../secret") }
        assertFailsWith<IOException> { backend.ensureDir("a/../b") }
        assertFailsWith<IOException> { backend.delete("../escape") }
        assertFailsWith<IOException> { backend.exists("./files") }
    }

    @Test fun cannotOverwriteOrReadDirectory() = runBlocking<Unit> {
        backend.save("kv/com.a/k1", "keep".toByteArray())
        assertFailsWith<IOException> { backend.save("kv", "not-a-dir".toByteArray()) }
        assertEquals("keep", backend.load("kv/com.a/k1").decodeToString())
        assertFailsWith<FileNotFoundException> { backend.load("kv") }
        assertTrue(root.listFiles().orEmpty().none { it.name.startsWith(".tmp-") })
    }

    @Test fun overwriteFallsBackToCopyWhenRenameUnsupportedWithoutLosingOldBlob() = runBlocking<Unit> {
        backend.save("files/blob", "v1".toByteArray())
        FakeDocumentsProvider.failRename = true
        try {
            backend.save("files/blob", "v2".toByteArray())
            assertEquals("v2", backend.load("files/blob").decodeToString())
            assertTrue(File(root, "files").listFiles().orEmpty().none { it.name.startsWith(".tmp-") })
        } finally {
            FakeDocumentsProvider.failRename = false
        }
    }
}
