package com.vayunmathur.files.platform

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Provider mirroring Android 10+ ExternalStorageProvider / DocumentsProvider:
 * delegates straight to [ParcelFileDescriptor.parseMode] so mode `"w"` does NOT
 * truncate, while `"wt"` does.
 */
class StrictModeFileProvider : ContentProvider() {
    companion object {
        lateinit var rootDir: File
        var lastWriteMode: String? = null
    }

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = File(rootDir, uri.lastPathSegment ?: "unnamed")
        if (mode.contains("w")) {
            lastWriteMode = mode
            file.parentFile?.mkdirs()
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String = "text/plain"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?,
    ): Int = 0
}

/** Provider that denies query and openFile with SecurityException. */
class HostileShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        throw SecurityException("no read grant")
    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?,
    ): Cursor = throw SecurityException("no query grant")
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?,
    ): Int = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowEnvironmentFix::class])
class FilesHardeningTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun tempDir(name: String): File =
        Files.createTempDirectory("files-hardening-$name-").toFile()

    private fun awaitCondition(timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadlineNanos = System.nanoTime() + timeoutMs * 1_000_000L
        while (!cond() && System.nanoTime() < deadlineNanos) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(20)
        }
        assertTrue(cond(), "condition not met within ${timeoutMs}ms")
    }

    @Test
    fun `text editor save truncates shorter content on Android 10 plus providers`() {
        val dir = tempDir("editor-trunc")
        try {
            StrictModeFileProvider.rootDir = dir
            StrictModeFileProvider.lastWriteMode = null
            Robolectric.buildContentProvider(StrictModeFileProvider::class.java)
                .create("strictdocs")
            val target = File(dir, "doc.txt").apply {
                writeText("original long text that must not leave trailing garbage")
            }
            val uri = Uri.parse("content://strictdocs/doc.txt")
            val editor = TextEditorViewModel(app)
            editor.save(uri, "short")
            awaitCondition { editor.initialContent.value == "short" }
            assertEquals("short", target.readText())
            assertEquals("wt", StrictModeFileProvider.lastWriteMode)
            assertFalse(editor.saveFailed.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `text editor load fails cleanly when file exceeds size limit`() {
        val dir = tempDir("editor-huge")
        try {
            StrictModeFileProvider.rootDir = dir
            Robolectric.buildContentProvider(StrictModeFileProvider::class.java)
                .create("strictdocs-huge")
            val huge = File(dir, "huge.txt")
            huge.outputStream().use { out ->
                val chunk = ByteArray(64 * 1024) { 'a'.code.toByte() }
                var written = 0L
                while (written <= MAX_TEXT_EDITOR_BYTES) {
                    out.write(chunk)
                    written += chunk.size
                }
            }
            val editor = TextEditorViewModel(app)
            editor.load(Uri.parse("content://strictdocs-huge/huge.txt"))
            awaitCondition { editor.loadFailed.value }
            assertTrue(editor.loadFailed.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `copyTreeSafely detects symlink cycles and removes partial output`() {
        val root = tempDir("copy-cycle")
        try {
            val src = File(root, "src").apply { mkdirs() }
            File(src, "a.txt").writeText("alpha")
            val sub = File(src, "sub").apply { mkdirs() }
            val linked = runCatching {
                Files.createSymbolicLink(File(sub, "loop").toPath(), src.toPath())
            }.isSuccess
            if (!linked) return
            val dest = File(root, "dest")
            assertFailsWith<IOException> { src.copyTreeSafely(dest) }
            assertFalse(
                Files.exists(dest.toPath(), LinkOption.NOFOLLOW_LINKS),
                "partial copy must be cleaned up when cycle is detected",
            )
            assertEquals("alpha", File(src, "a.txt").readText())
        } finally {
            root.deleteTreeWithoutFollowingLinks()
        }
    }

    @Test
    fun `atomicMoveTo refuses moving into descendant and preserves dangling symlink target`() {
        val root = tempDir("move-guards")
        try {
            val outer = File(root, "outer").apply { mkdirs() }
            val inner = File(outer, "inner").apply { mkdirs() }
            assertFailsWith<IOException> { outer.atomicMoveTo(File(inner, "outer")) }
            assertTrue(outer.isDirectory)

            val src = File(root, "src.txt").apply { writeText("src") }
            val dangling = File(root, "dangling.txt")
            val linked = runCatching {
                Files.createSymbolicLink(dangling.toPath(), File(root, "missing").toPath())
            }.isSuccess
            if (linked) {
                assertFailsWith<IOException> { src.atomicMoveTo(dangling) }
                assertTrue(Files.isSymbolicLink(dangling.toPath()))
                assertEquals("src", src.readText())
                // uniqueDestination must also avoid colliding with a dangling symlink
                assertEquals("dangling (1).txt", uniqueDestination(root, "dangling.txt").name)
            }
        } finally {
            root.deleteTreeWithoutFollowingLinks()
        }
    }

    @Test
    fun `sanitizedFileName rejects nul bytes and mimeFor handles uppercase extensions`() {
        assertNull(sanitizedFileName("bad\u0000name.txt"))
        val vm = FilesViewModel(app)
        assertEquals("text/plain", vm.mimeFor(File("README.TXT")))
        assertEquals("image/png", vm.mimeFor(File("PHOTO.PNG")))
        assertEquals("image/jpeg", vm.mimeFor(File("IMG_0001.JPG")))
    }

    @Test
    fun `saveIncomingUris handles provider SecurityException without crashing`() {
        val dir = tempDir("hostile-share")
        try {
            Robolectric.buildContentProvider(HostileShareProvider::class.java)
                .create("hostileshare")
            val vm = FilesViewModel(app)
            vm.navigateTo(dir)
            awaitCondition { vm.currentDirectory.value == dir }
            vm.setIncomingUris(listOf(Uri.parse("content://hostileshare/secret.txt")))
            vm.saveIncomingUris()
            awaitCondition { vm.incomingUris.value == null }
            assertEquals(emptyList<File>(), dir.listFiles()?.toList().orEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
