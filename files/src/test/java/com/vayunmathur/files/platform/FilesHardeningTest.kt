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

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor {
        val file = File(rootDir, uri.lastPathSegment ?: "unnamed")
        if (mode.contains("w")) {
            lastWriteMode = mode
            file.parentFile?.mkdirs()
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String = "text/plain"

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

/** Provider that denies query and openFile with SecurityException. */
class HostileShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor = throw SecurityException("no read grant")

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor = throw SecurityException("no query grant")

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowEnvironmentFix::class])
class FilesHardeningTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun tempDir(name: String): File = Files.createTempDirectory("files-hardening-$name-").toFile()

    private fun awaitCondition(
        timeoutMs: Long = 10_000,
        cond: () -> Boolean,
    ) {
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
            Robolectric
                .buildContentProvider(StrictModeFileProvider::class.java)
                .create("strictdocs")
            val target =
                File(dir, "doc.txt").apply {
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
            Robolectric
                .buildContentProvider(StrictModeFileProvider::class.java)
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
            val linked =
                runCatching {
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
            val linked =
                runCatching {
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
            Robolectric
                .buildContentProvider(HostileShareProvider::class.java)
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

    @Test
    fun `category mode stays on category when sort or hidden changes`() {
        val dir = tempDir("cat-sort")
        try {
            File(dir, "unrelated-real-file.txt").writeText("real")
            val vm = FilesViewModel(app)
            vm.navigateTo(dir)
            awaitCondition {
                vm.entries.value.second
                    .any { it.name == "unrelated-real-file.txt" }
            }
            vm.openCategory(FileCategory.IMAGES)
            awaitCondition {
                vm.categoryTitle.value != null &&
                    vm.entries.value.second
                        .isEmpty()
            }
            // Changing sort or hidden must reload the category, never the old real folder.
            vm.setSortBy(SortBy.DATE)
            vm.toggleHidden()
            Thread.sleep(250)
            ShadowLooper.idleMainLooper()
            assertTrue(vm.isCategoryMode())
            assertTrue(
                vm.entries.value.second
                    .none { it.name == "unrelated-real-file.txt" },
                "category listing was clobbered by real directory files: ${vm.entries.value}",
            )
            vm.toggleHidden()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `atomicMoveTo refuses moving file onto symlink pointing to itself`() {
        val root = tempDir("move-self-link")
        try {
            val file = File(root, "real.txt").apply { writeText("keep") }
            val link = File(root, "alias.txt")
            val linked =
                runCatching {
                    Files.createSymbolicLink(link.toPath(), file.toPath())
                }.isSuccess
            if (!linked) return
            assertFailsWith<java.nio.file.FileAlreadyExistsException> { file.atomicMoveTo(link) }
            assertTrue(file.isFile)
            assertTrue(Files.isSymbolicLink(link.toPath()))
            assertEquals("keep", file.readText())
        } finally {
            root.deleteTreeWithoutFollowingLinks()
        }
    }

    @Test
    fun `isPathWithin handles filesystem root and ArchiveLimits rejects nul bytes`() {
        assertTrue(isPathWithin("/", "/storage/emulated/0"))
        assertTrue(isPathWithin("/", "/"))
        assertFalse(isPathWithin("/out", "/out-evil/x"))
        assertTrue(isPathWithin("/out", "/out/sub"))
        assertNull(ArchiveLimits.resolveEntry(File("/tmp/out").canonicalFile, "bad\u0000name.txt"))
    }

    @Test
    fun `cut paste into same directory keeps original name without suffixing`() {
        val dir = tempDir("cut-same-dir")
        try {
            val original = File(dir, "report.txt").apply { writeText("body") }
            val vm = FilesViewModel(app)
            vm.navigateTo(dir)
            awaitCondition {
                vm.entries.value.second
                    .any { it.name == "report.txt" }
            }
            vm.addToSelection(
                vm.entries.value.second
                    .first { it.name == "report.txt" },
            )
            vm.cutSelection()
            vm.pasteHere()
            awaitCondition { vm.clipboard.value.isEmpty() }
            assertEquals("body", original.readText())
            assertFalse(File(dir, "report (1).txt").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `text editor saves file uri atomically and preserves symlinks`() {
        val dir = tempDir("editor-atomic")
        try {
            val real = File(dir, "doc.txt").apply { writeText("before") }
            val link = File(dir, "link.txt")
            val editor = TextEditorViewModel(app)
            editor.save(Uri.fromFile(real), "after")
            awaitCondition { editor.initialContent.value == "after" }
            assertEquals("after", real.readText())
            assertTrue(dir.listFiles()?.none { it.name.endsWith(".tmp") } == true)

            val linked =
                runCatching {
                    Files.createSymbolicLink(link.toPath(), real.toPath())
                }.isSuccess
            if (linked) {
                editor.save(Uri.fromFile(link), "via-link")
                awaitCondition { editor.initialContent.value == "via-link" }
                assertTrue(Files.isSymbolicLink(link.toPath()), "symlink must remain a symlink")
                assertEquals("via-link", real.readText())
            }
        } finally {
            dir.deleteTreeWithoutFollowingLinks()
        }
    }

    @Test
    fun `unzip worker handles malformed utf8 entry cleanly`() {
        val dir = tempDir("unzip-malformed")
        try {
            // Craft a zip with a normal file followed by an entry whose filename has invalid UTF-8.
            val zipFile = File(dir, "bad-utf8.zip")
            java.util.zip.ZipOutputStream(zipFile.outputStream()).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry("first.txt"))
                out.write("ok".toByteArray())
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("XXXX"))
                out.write("bad".toByteArray())
                out.closeEntry()
            }
            // Corrupt "XXXX" to invalid UTF-8 bytes (0xFF 0xFE 0xFD 0xFC) in both local & central headers.
            val bytes = zipFile.readBytes()
            val marker = "XXXX".toByteArray()
            val bad = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0xFD.toByte(), 0xFC.toByte())
            for (i in 0..bytes.size - marker.size) {
                if (marker.indices.all { bytes[i + it] == marker[it] }) {
                    for (j in bad.indices) bytes[i + j] = bad[j]
                }
            }
            zipFile.writeBytes(bytes)

            val dest = File(dir, "out").apply { mkdirs() }
            val worker =
                androidx.work.testing
                    .TestListenableWorkerBuilder<UnzipWorker>(app)
                    .setInputData(
                        androidx.work.workDataOf(
                            "zip_path" to zipFile.absolutePath,
                            "dest_path" to dest.absolutePath,
                            "size_budget" to 100_000L,
                        ),
                    ).build()
            val result = kotlinx.coroutines.runBlocking { worker.doWork() }
            assertEquals(
                androidx.work.ListenableWorker.Result
                    .failure(),
                result,
            )
            assertFalse(
                File(dest, "first.txt").exists(),
                "partial output must be cleaned up when ZipInputStream throws IllegalArgumentException",
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `unzip worker ignores non-dir root entry cleanly`() {
        val dir = tempDir("unzip-dot")
        try {
            // Non-directory entry "." must be ignored instead of clobbering destDir.
            val dotZip = File(dir, "dot.zip")
            java.util.zip.ZipOutputStream(dotZip.outputStream()).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry("."))
                out.write("ignored".toByteArray())
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("good.txt"))
                out.write("good".toByteArray())
                out.closeEntry()
            }
            val destDot = File(dir, "out-dot")
            val dotWorker =
                androidx.work.testing
                    .TestListenableWorkerBuilder<UnzipWorker>(app)
                    .setInputData(
                        androidx.work.workDataOf(
                            "zip_path" to dotZip.absolutePath,
                            "dest_path" to destDot.absolutePath,
                            "size_budget" to 100_000L,
                        ),
                    ).build()
            assertEquals(
                androidx.work.ListenableWorker.Result
                    .success(),
                kotlinx.coroutines.runBlocking { dotWorker.doWork() },
            )
            assertTrue(destDot.isDirectory)
            assertEquals("good", File(destDot, "good.txt").readText())
        } finally {
            dir.deleteRecursively()
        }
    }
}
