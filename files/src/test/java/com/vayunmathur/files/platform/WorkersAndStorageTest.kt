package com.vayunmathur.files.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.vayunmathur.files.data.saf.StorageUris
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowEnvironmentFix::class])
class WorkersAndStorageTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun tempDir(name: String): File = File(ctx.cacheDir, "worker-$name-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun `zip worker archives files and folders`() {
        runBlocking {
            val dir = tempDir("zip")
            val srcFile = File(dir, "a.txt").apply { writeText("alpha") }
            val srcDir = File(dir, "folder").apply { mkdirs() }
            File(srcDir, "b.txt").writeText("beta")
            File(dir, "emptyDir").mkdirs()
            val dest = File(dir, "out.zip")
            val worker =
                TestListenableWorkerBuilder<ZipWorker>(ctx)
                    .setInputData(
                        workDataOf(
                            "source_paths" to
                                arrayOf(srcFile.absolutePath, srcDir.absolutePath, File(dir, "emptyDir").absolutePath),
                            "dest_path" to dest.absolutePath,
                        ),
                    ).build()
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertTrue(dest.isFile)
            ZipFile(dest).use { zf ->
                val names =
                    zf
                        .entries()
                        .asSequence()
                        .map { it.name }
                        .toSet()
                assertTrue("a.txt" in names)
                assertTrue("folder/b.txt" in names)
                assertTrue("emptyDir/" in names)
                assertEquals("alpha", zf.getInputStream(zf.getEntry("a.txt")).readBytes().decodeToString())
            }
            dir.deleteRecursively()
        }
    }

    private fun zipWorker(
        sources: Array<String>,
        dest: File,
    ) = TestListenableWorkerBuilder<ZipWorker>(ctx)
        .setInputData(
            workDataOf(
                "source_paths" to sources,
                "dest_path" to dest.absolutePath,
            ),
        ).build()

    @Test
    fun `zip worker refuses existing destination and destination as source`() {
        runBlocking {
            val dir = tempDir("zip-clash")
            val srcFile = File(dir, "a.txt").apply { writeText("alpha") }
            val existing = File(dir, "out.zip").apply { writeText("keep me") }
            assertEquals(
                ListenableWorker.Result.failure(),
                zipWorker(arrayOf(srcFile.absolutePath), existing).doWork(),
            )
            assertEquals("keep me", existing.readText())
            // the archive must never be one of its own sources (it would be
            // truncated before being read)
            assertEquals(
                ListenableWorker.Result.failure(),
                zipWorker(arrayOf(srcFile.absolutePath), srcFile).doWork(),
            )
            assertEquals("alpha", srcFile.readText())
            dir.deleteRecursively()
        }
    }

    @Test
    fun `zip worker deletes its partial archive on failure`() {
        runBlocking {
            val dir = tempDir("zip-partial")
            val srcFile = File(dir, "a.txt").apply { writeText("alpha") }
            val dest = File(dir, "out.zip")
            // the same source twice makes ZipOutputStream reject the duplicate entry
            assertEquals(
                ListenableWorker.Result.failure(),
                zipWorker(arrayOf(srcFile.absolutePath, srcFile.absolutePath), dest).doWork(),
            )
            assertFalse(dest.exists())
            dir.deleteRecursively()
        }
    }

    @Test
    fun `zip worker fails without input`() {
        runBlocking {
            val worker = TestListenableWorkerBuilder<ZipWorker>(ctx).build()
            assertEquals(ListenableWorker.Result.failure(), worker.doWork())
        }
    }

    @Test
    fun `unzip worker extracts and refuses zip slip and budget`() {
        runBlocking {
            val dir = tempDir("unzip")
            // build an archive with a normal entry, a nested entry and an evil entry
            val zipFile = File(dir, "in.zip")
            java.util.zip.ZipOutputStream(zipFile.outputStream()).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry("hello.txt"))
                out.write("hello".toByteArray())
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("sub/world.txt"))
                out.write("world".toByteArray())
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("../evil.txt"))
                out.write("evil".toByteArray())
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("emptydir/"))
                out.closeEntry()
            }
            val destDir = File(dir, "out").apply { mkdirs() }
            val worker =
                TestListenableWorkerBuilder<UnzipWorker>(ctx)
                    .setInputData(
                        workDataOf(
                            "zip_path" to zipFile.absolutePath,
                            "dest_path" to destDir.absolutePath,
                            "size_budget" to 1_000_000L,
                        ),
                    ).build()
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertEquals("hello", File(destDir, "hello.txt").readText())
            assertEquals("world", File(destDir, "sub/world.txt").readText())
            assertFalse(File(dir, "evil.txt").exists())
            assertTrue(File(destDir, "emptydir").isDirectory)

            // tiny budget: extraction is refused and partial output cleaned up
            val dest2 = File(dir, "out2").apply { mkdirs() }
            val stingy =
                TestListenableWorkerBuilder<UnzipWorker>(ctx)
                    .setInputData(
                        workDataOf(
                            "zip_path" to zipFile.absolutePath,
                            "dest_path" to dest2.absolutePath,
                            "size_budget" to 2L,
                        ),
                    ).build()
            assertEquals(ListenableWorker.Result.failure(), stingy.doWork())
            assertFalse(File(dest2, "hello.txt").exists())

            val noInput = TestListenableWorkerBuilder<UnzipWorker>(ctx).build()
            assertEquals(ListenableWorker.Result.failure(), noInput.doWork())
            dir.deleteRecursively()
        }
    }

    @Test
    fun `unzip worker removes directories it created when extraction fails`() {
        runBlocking {
            val dir = tempDir("unzip-dirs")
            val zipFile = File(dir, "in.zip")
            java.util.zip.ZipOutputStream(zipFile.outputStream()).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry("sub/world.txt"))
                out.write("world".toByteArray())
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("emptydir/"))
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("hello.txt"))
                out.write("hello".toByteArray())
                out.closeEntry()
            }
            val destDir = File(dir, "out").apply { mkdirs() }
            // A pre-existing empty folder is not this run's output and must survive cleanup.
            File(destDir, "keep").mkdirs()
            val worker =
                TestListenableWorkerBuilder<UnzipWorker>(ctx)
                    .setInputData(
                        workDataOf(
                            "zip_path" to zipFile.absolutePath,
                            "dest_path" to destDir.absolutePath,
                            // Exactly enough for sub/world.txt: hello.txt then blows the budget.
                            "size_budget" to 5L,
                        ),
                    ).build()
            assertEquals(ListenableWorker.Result.failure(), worker.doWork())
            assertFalse(File(destDir, "sub/world.txt").exists())
            assertFalse(File(destDir, "sub").exists(), "failed extraction must not leave directories it created")
            assertFalse(File(destDir, "emptydir").exists(), "failed extraction must not leave directories it created")
            assertFalse(File(destDir, "hello.txt").exists())
            assertTrue(File(destDir, "keep").isDirectory)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `unzip worker refuses to overwrite an existing file`() {
        runBlocking {
            val dir = tempDir("unzip-clash")
            val zipFile = File(dir, "in.zip")
            java.util.zip.ZipOutputStream(zipFile.outputStream()).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry("fresh.txt"))
                out.write("fresh".toByteArray())
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("hello.txt"))
                out.write("replacement".toByteArray())
                out.closeEntry()
            }
            val destDir = File(dir, "out").apply { mkdirs() }
            File(destDir, "hello.txt").writeText("original")
            val worker =
                TestListenableWorkerBuilder<UnzipWorker>(ctx)
                    .setInputData(
                        workDataOf(
                            "zip_path" to zipFile.absolutePath,
                            "dest_path" to destDir.absolutePath,
                            "size_budget" to 1_000_000L,
                        ),
                    ).build()
            assertEquals(ListenableWorker.Result.failure(), worker.doWork())
            // the pre-existing file is untouched and this run's partial output is gone
            assertEquals("original", File(destDir, "hello.txt").readText())
            assertFalse(File(destDir, "fresh.txt").exists())
            dir.deleteRecursively()
        }
    }

    @Test
    fun `zip worker skips symlink cycles and external symlinks without crashing`() {
        runBlocking {
            val dir = tempDir("zip-symlink")
            val outside = tempDir("zip-outside")
            File(outside, "secret.txt").writeText("secret")
            val srcDir = File(dir, "folder").apply { mkdirs() }
            File(srcDir, "keep.txt").writeText("keep")
            val linkOnlyDir = File(srcDir, "linkonly").apply { mkdirs() }
            val linked =
                runCatching {
                    java.nio.file.Files
                        .createSymbolicLink(File(srcDir, "loop").toPath(), srcDir.toPath())
                    java.nio.file.Files
                        .createSymbolicLink(File(srcDir, "escape").toPath(), outside.toPath())
                    java.nio.file.Files
                        .createSymbolicLink(File(linkOnlyDir, "up").toPath(), srcDir.toPath())
                }.isSuccess
            if (!linked) {
                dir.deleteRecursively()
                outside.deleteRecursively()
                return@runBlocking
            }
            val dest = File(dir, "out.zip")
            assertEquals(
                ListenableWorker.Result.success(),
                zipWorker(arrayOf(srcDir.absolutePath), dest).doWork(),
            )
            ZipFile(dest).use { zf ->
                val names =
                    zf
                        .entries()
                        .asSequence()
                        .map { it.name }
                        .toSet()
                assertTrue("folder/keep.txt" in names)
                assertTrue("folder/linkonly/" in names)
                assertTrue(names.none { it.contains("loop") || it.contains("escape") || it.contains("secret") })
            }
            // Dangling symlink at destination is also refused rather than followed.
            val danglingDest = File(dir, "dangling.zip")
            val outsideTarget = File(outside, "created.zip")
            java.nio.file.Files
                .createSymbolicLink(danglingDest.toPath(), outsideTarget.toPath())
            assertEquals(
                ListenableWorker.Result.failure(),
                zipWorker(arrayOf(File(srcDir, "keep.txt").absolutePath), danglingDest).doWork(),
            )
            assertFalse(outsideTarget.exists())
            dir.deleteTreeWithoutFollowingLinks()
            outside.deleteRecursively()
        }
    }

    @Test
    fun `unzip worker allows empty files at exact budget and refuses dangling symlink`() {
        runBlocking {
            val dir = tempDir("unzip-edge")
            val zipExact = File(dir, "exact.zip")
            java.util.zip.ZipOutputStream(zipExact.outputStream()).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry("data.txt"))
                out.write("12345".toByteArray())
                out.closeEntry()
                out.putNextEntry(java.util.zip.ZipEntry("empty.txt"))
                out.closeEntry()
            }
            val destExact = File(dir, "out-exact").apply { mkdirs() }
            val exactWorker =
                TestListenableWorkerBuilder<UnzipWorker>(ctx)
                    .setInputData(
                        workDataOf(
                            "zip_path" to zipExact.absolutePath,
                            "dest_path" to destExact.absolutePath,
                            "size_budget" to 5L,
                        ),
                    ).build()
            assertEquals(ListenableWorker.Result.success(), exactWorker.doWork())
            assertEquals("12345", File(destExact, "data.txt").readText())
            assertTrue(File(destExact, "empty.txt").isFile)
            assertEquals(0L, File(destExact, "empty.txt").length())

            // Pre-existing dangling symlink at entry path must not be followed to create a file outside destDir.
            val destLink = File(dir, "out-link").apply { mkdirs() }
            val outsideTarget = File(dir, "outside-target.txt")
            val linked =
                runCatching {
                    java.nio.file.Files
                        .createSymbolicLink(File(destLink, "data.txt").toPath(), outsideTarget.toPath())
                }.isSuccess
            if (linked) {
                val linkWorker =
                    TestListenableWorkerBuilder<UnzipWorker>(ctx)
                        .setInputData(
                            workDataOf(
                                "zip_path" to zipExact.absolutePath,
                                "dest_path" to destLink.absolutePath,
                                "size_budget" to 100L,
                            ),
                        ).build()
                assertEquals(ListenableWorker.Result.failure(), linkWorker.doWork())
                assertFalse(outsideTarget.exists())
            }
            dir.deleteTreeWithoutFollowingLinks()
        }
    }

    @Test
    fun `unzip worker refuses directory entry blocked by existing file`() {
        runBlocking {
            val dir = tempDir("unzip-blocked")
            // Directory entry whose ancestor is an existing file must fail instead of silently succeeding.
            val zipDirBlocked = File(dir, "blocked-dir.zip")
            java.util.zip.ZipOutputStream(zipDirBlocked.outputStream()).use { out ->
                out.putNextEntry(java.util.zip.ZipEntry("blocker/sub/"))
                out.closeEntry()
            }
            val destBlocked = File(dir, "out-blocked").apply { mkdirs() }
            File(destBlocked, "blocker").writeText("i am a file")
            val blockedWorker =
                TestListenableWorkerBuilder<UnzipWorker>(ctx)
                    .setInputData(
                        workDataOf(
                            "zip_path" to zipDirBlocked.absolutePath,
                            "dest_path" to destBlocked.absolutePath,
                            "size_budget" to 100L,
                        ),
                    ).build()
            assertEquals(ListenableWorker.Result.failure(), blockedWorker.doWork())
            dir.deleteTreeWithoutFollowingLinks()
        }
    }

    @Test
    fun `storage uris mime matching`() {
        assertEquals("text/plain", StorageUris.mimeTypeOf(File("a.txt")))
        assertEquals("image/png", StorageUris.mimeTypeOf(File("a.PNG")))
        assertEquals("application/octet-stream", StorageUris.mimeTypeOf(File("a.unknownext")))
        assertTrue(StorageUris.matchesMime(File("a.txt"), emptyList()))
        assertTrue(StorageUris.matchesMime(File("a.txt"), listOf("*/*")))
        assertTrue(StorageUris.matchesMime(File("a.txt"), listOf("text/plain")))
        assertTrue(StorageUris.matchesMime(File("a.txt"), listOf("text/*")))
        assertTrue(StorageUris.matchesMime(File("photo.jpg"), listOf("image/*", "text/plain")))
        assertFalse(StorageUris.matchesMime(File("a.txt"), listOf("image/*")))
        assertFalse(StorageUris.matchesMime(File("a.txt"), listOf("noslash")))
        assertTrue(StorageUris.matchesMime(File("a.txt"), listOf("*/plain")))
        assertTrue(StorageUris.matchesMime(File("a.txt"), listOf("TEXT/PLAIN; charset=utf-8")))
        assertTrue(StorageUris.matchesMime(File("photo.jpg"), listOf("Image/*")))
        // no known volume in the sandbox: document ids are unavailable rather than wrong
        val anyFile = File(ctx.cacheDir, "x.txt").apply { writeText("x") }
        val docId = StorageUris.documentIdFor(ctx, anyFile)
        assertTrue(docId == null || docId.contains(":"))
        // Files outside every configured FileProvider root are refused, which is
        // what keeps a stray path from being handed to another app.
        val outside = File(ctx.cacheDir, "outside-${System.nanoTime()}.txt").apply { writeText("x") }
        val refused = runCatching { StorageUris.fileProviderUriFor(ctx, outside) }
        assertTrue(refused.isFailure)
    }
}
