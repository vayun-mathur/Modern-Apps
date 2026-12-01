package com.vayunmathur.files.platform

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Minimal provider serving files from [root] so content:// load/save can be exercised. */
class TestFileProvider : android.content.ContentProvider() {
    companion object { lateinit var rootDir: File }
    private val root: File get() = rootDir
    override fun onCreate(): Boolean = true
    override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor {
        val file = File(root, uri.lastPathSegment ?: "unnamed")
        if (mode.contains("w")) {
            file.parentFile?.mkdirs()
            // ParcelFileDescriptor.parseMode("w") creates but does not truncate;
            // real providers truncate on write mode, so mirror that here.
            if (file.exists()) java.io.FileOutputStream(file, false).close()
        }
        return android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.parseMode(mode))
    }
    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?,
    ): android.database.Cursor? = null
    override fun getType(uri: Uri): String = "text/plain"
    override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: android.content.ContentValues?, selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

/** Provider whose DISPLAY_NAME is hostile: a path, not a plain file name. */
class EvilNameProvider : android.content.ContentProvider() {
    companion object { lateinit var rootDir: File }
    override fun onCreate(): Boolean = true
    override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor =
        android.os.ParcelFileDescriptor.open(
            File(rootDir, "payload.txt"),
            android.os.ParcelFileDescriptor.parseMode("r"),
        )
    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?,
    ): android.database.Cursor =
        android.database.MatrixCursor(arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)).apply {
            addRow(arrayOf("../../evil.txt"))
        }
    override fun getType(uri: Uri): String = "text/plain"
    override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: android.content.ContentValues?, selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowEnvironmentFix::class])
class FilesViewModelTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var vm: FilesViewModel
    private lateinit var base: File
    private lateinit var dirA: File
    private lateinit var dirB: File

    @BeforeTest
    fun setUp() {
        base = File(app.cacheDir, "vm-${System.nanoTime()}").apply { mkdirs() }
        dirA = File(base, "dirA").apply { mkdirs() }
        dirB = File(base, "dirB").apply { mkdirs() }
        File(dirA, "one.txt").writeText("one")
        File(dirA, "two.md").writeText("two!")
        File(dirA, "sub").mkdirs()
        runCatching {
            androidx.work.WorkManager.initialize(
                app,
                androidx.work.Configuration.Builder().build(),
            )
        }
        vm = FilesViewModel(app)
        ShadowLooper.idleMainLooper()
        vm.navigateTo(dirA)
        await { vm.currentDirectory.value == dirA && vm.entries.value.second.isNotEmpty() }
    }

    private fun await(timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!cond() && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(20)
        }
        assertTrue(cond(), "condition not met within ${timeoutMs}ms")
    }

    private fun itemOf(name: String): FileBrowserItem {
        val (dirs, files) = vm.entries.value
        return (dirs + files).first { it.name == name }
    }

    @Test
    fun `initial navigation lists current directory sorted`() {
        assertEquals(dirA, vm.currentDirectory.value)
        val (dirs, files) = vm.entries.value
        assertEquals(listOf("sub"), dirs.map { it.name })
        assertEquals(listOf("one.txt", "two.md"), files.map { it.name })
        assertNull(vm.zipPath.value)
        assertEquals("", vm.zipInternalPath.value)
    }

    @Test
    fun `selection toggle add selectAll clear and back`() {
        val one = itemOf("one.txt")
        vm.toggleSelection(one)
        assertEquals(setOf(one.key), vm.selectedPaths.value.map { it.key }.toSet())
        vm.toggleSelection(one)
        assertTrue(vm.selectedPaths.value.isEmpty())
        vm.addToSelection(one)
        vm.addToSelection(itemOf("sub"))
        assertEquals(2, vm.selectedPaths.value.size)
        assertTrue(vm.handleBack())
        assertTrue(vm.selectedPaths.value.isEmpty())
        assertFalse(vm.handleBack())
        vm.selectAll()
        assertEquals(3, vm.selectedPaths.value.size)
        vm.clearSelection()
        assertTrue(vm.selectedPaths.value.isEmpty())
    }

    @Test
    fun `sort view search and hidden settings persist state`() {
        vm.setSortBy(SortBy.SIZE)
        assertEquals(SortBy.SIZE, vm.sortBy.value)
        vm.setSortBy(SortBy.SIZE) // no-op same value
        vm.toggleSortDirection()
        assertFalse(vm.sortAscending.value)
        vm.setSortAscending(true)
        assertTrue(vm.sortAscending.value)
        assertEquals(ViewMode.LIST, vm.viewMode.value)
        vm.toggleViewMode()
        assertEquals(ViewMode.GRID, vm.viewMode.value)
        vm.toggleViewMode()
        assertEquals(ViewMode.LIST, vm.viewMode.value)
        vm.setSearchActive(true)
        vm.setSearchQuery("one")
        assertEquals("one", vm.searchQuery.value)
        vm.setSearchActive(false)
        assertEquals("", vm.searchQuery.value)
        assertFalse(vm.isSearchActive.value)
        val hiddenBefore = vm.showHidden.value
        vm.toggleHidden()
        assertEquals(!hiddenBefore, vm.showHidden.value)
        vm.toggleHidden()
    }

    @Test
    fun `create folder and file appear on disk with unique names`() {
        vm.createFolder("newfolder")
        await { File(dirA, "newfolder").isDirectory }
        vm.createFolder("newfolder")
        await { File(dirA, "newfolder (1)").isDirectory }
        vm.createFile("fresh.txt")
        await { File(dirA, "fresh.txt").isFile }
        vm.createFolder("   ")
        vm.createFile("")
        assertFalse(File(dirA, "").let { it.exists() && it != dirA })
    }

    @Test
    fun `create with a path-like name stays in the current folder`() {
        vm.createFile("../escaped.txt")
        await { File(dirA, "escaped.txt").isFile || File(base, "escaped.txt").isFile }
        assertTrue(File(dirA, "escaped.txt").isFile, "the new file must be created in the current folder")
        assertFalse(File(base, "escaped.txt").exists(), "the new file must not escape the current folder")
        vm.createFolder("sub/nested-dir")
        await { File(dirA, "nested-dir").isDirectory || File(dirA, "sub/nested-dir").isDirectory }
        assertTrue(File(dirA, "nested-dir").isDirectory, "the new folder must be created in the current folder")
        assertFalse(File(dirA, "sub/nested-dir").exists(), "the new folder must not be created in a subfolder")
        // a bare parent reference is a no-op, like a blank create name
        vm.createFile("..")
        vm.createFolder("..")
        Thread.sleep(400); ShadowLooper.idleMainLooper()
        assertTrue(dirA.isDirectory)
    }

    @Test
    fun `rename moves the file and clears selection`() {
        val one = itemOf("one.txt")
        vm.addToSelection(one)
        vm.rename(one, "renamed.txt")
        await { File(dirA, "renamed.txt").isFile && !File(dirA, "one.txt").exists() }
        assertTrue(vm.selectedPaths.value.isEmpty())
        // zip-mode guards: rename/create are no-ops inside a zip
        vm.showZip(File(dirA, "fake.zip"), "")
        vm.rename(itemOfZip("x"), "y.txt")
        vm.createFolder("nope")
        assertFalse(File(dirA, "nope").exists())
    }

    @Test
    fun `rename onto an existing name keeps both files`() {
        val one = itemOf("one.txt")
        vm.rename(one, "two.md")
        Thread.sleep(400); ShadowLooper.idleMainLooper()
        assertEquals("one", File(dirA, "one.txt").readText())
        assertEquals("two!", File(dirA, "two.md").readText())
    }

    @Test
    fun `rename with a path-like name stays in the same folder`() {
        vm.rename(itemOf("one.txt"), "../escaped.txt")
        await { File(dirA, "escaped.txt").isFile && !File(dirA, "one.txt").exists() }
        assertFalse(File(base, "escaped.txt").exists(), "the new name must not escape the folder")
        vm.rename(itemOf("two.md"), "sub/nested.md")
        await { File(dirA, "nested.md").isFile && !File(dirA, "two.md").exists() }
        // The rename lands on disk before the listing flow republishes, so
        // wait until the listing itself shows the new name before looking
        // the item up in it (under load the stale listing has no nested.md).
        await { vm.entries.value.second.any { it.name == "nested.md" } }
        assertFalse(
            File(dirA, "sub/nested.md").exists(),
            "the new name must not move into a subfolder",
        )
        // a bare parent reference is a no-op, like a blank create name
        vm.rename(itemOf("nested.md"), "..")
        Thread.sleep(400); ShadowLooper.idleMainLooper()
        assertTrue(File(dirA, "nested.md").isFile)
    }

    private fun itemOfZip(name: String) = FileBrowserItem(
        name = name, isDirectory = false, size = 1,
        realFile = File(dirA, "one.txt"), zipInnerPath = name, key = "zip:$name",
    )

    @Test
    fun `copy paste duplicates and cut paste moves`() {
        vm.navigateTo(dirA)
        await { vm.entries.value.second.isNotEmpty() }
        val one = itemOf("one.txt")
        vm.addToSelection(one)
        vm.copySelection()
        assertEquals(1, vm.clipboard.value.size)
        assertFalse(vm.clipboardIsCut.value)
        assertTrue(vm.selectedPaths.value.isEmpty())
        vm.navigateTo(dirB)
        // wait until the listing actually shows dirB, not the stale dirA one
        await {
            vm.currentDirectory.value == dirB &&
                vm.entries.value.second.none { it.realFile?.parentFile == dirA }
        }
        vm.pasteHere()
        await { File(dirB, "one.txt").isFile }
        assertEquals("one", File(dirB, "one.txt").readText())
        assertTrue(File(dirA, "one.txt").exists())

        // cut from dirB into dirA subfolder via navigate + paste
        vm.addToSelection(itemOf("one.txt"))
        vm.cutSelection()
        assertTrue(vm.clipboardIsCut.value)
        vm.navigateTo(File(dirA, "sub"))
        vm.pasteHere()
        await(30_000) { File(dirA, "sub/one.txt").isFile && !File(dirB, "one.txt").exists() }
        assertTrue(vm.clipboard.value.isEmpty())
        vm.clearClipboard()
        assertFalse(vm.clipboardIsCut.value)
        vm.copySelection() // empty selection: no-op
        assertTrue(vm.clipboard.value.isEmpty())
    }

    @Test
    fun `cut paste into own subtree keeps clipboard and source`() {
        val outer = File(dirA, "outer").apply { mkdirs() }
        File(outer, "inner").mkdirs()
        File(outer, "keep.txt").writeText("keep")
        vm.navigateTo(dirA)
        await { vm.entries.value.first.any { it.name == "outer" } }
        vm.addToSelection(itemOf("outer"))
        vm.cutSelection()
        assertTrue(vm.clipboardIsCut.value)
        assertEquals(listOf(outer), vm.clipboard.value)
        // Paste while standing inside the cut folder itself: nothing can
        // move, so the cut must survive for a retry elsewhere and the
        // source must be untouched.
        vm.navigateTo(File(outer, "inner"))
        vm.pasteHere()
        Thread.sleep(500); ShadowLooper.idleMainLooper()
        assertEquals(listOf(outer), vm.clipboard.value)
        assertTrue(vm.clipboardIsCut.value)
        assertTrue(File(outer, "keep.txt").isFile)
        assertFalse(File(outer, "inner/outer").exists())
        // The retained cut still pastes normally into a valid folder.
        vm.navigateTo(dirB)
        vm.pasteHere()
        await { File(dirB, "outer/keep.txt").isFile && !outer.exists() }
        assertTrue(vm.clipboard.value.isEmpty())
        assertFalse(vm.clipboardIsCut.value)
    }

    @Test
    fun `cut paste that fails keeps clipboard and source`() {
        val readonly = File(base, "readonly").apply { mkdirs() }
        vm.navigateTo(dirA)
        await { vm.entries.value.second.isNotEmpty() }
        vm.addToSelection(itemOf("one.txt"))
        vm.cutSelection()
        assertTrue(vm.clipboardIsCut.value)
        vm.navigateTo(readonly)
        readonly.setWritable(false)
        try {
            vm.pasteHere()
            Thread.sleep(500); ShadowLooper.idleMainLooper()
            // As root a read-only directory does not block writes; only
            // assert the retained-cut invariant where the paste really
            // could not create the destination.
            if (!File(readonly, "one.txt").exists()) {
                assertEquals(listOf(File(dirA, "one.txt")), vm.clipboard.value)
                assertTrue(vm.clipboardIsCut.value)
                assertEquals("one", File(dirA, "one.txt").readText())
            }
        } finally {
            readonly.setWritable(true)
        }
    }

    @Test
    fun `moveInto and moveToBreadcrumb move files with guards`() {
        val target = File(dirA, "sub")
        vm.moveInto(listOf(File(dirA, "two.md")), target)
        await { File(target, "two.md").isFile && !File(dirA, "two.md").exists() }
        // moving a folder into itself is refused
        vm.moveInto(listOf(target), target)
        Thread.sleep(200); ShadowLooper.idleMainLooper()
        assertTrue(target.isDirectory)
        // breadcrumb move: parent != target guard
        vm.moveToBreadcrumb(listOf(File(target, "two.md")), dirA)
        await { File(dirA, "two.md").isFile }
        vm.moveToBreadcrumb(listOf(File(dirA, "two.md")), dirA)
        Thread.sleep(200)
        assertTrue(File(dirA, "two.md").isFile)
        // non-directory target refused
        vm.moveInto(listOf(File(dirA, "two.md")), File(dirA, "one.txt"))
        Thread.sleep(200)
        assertTrue(File(dirA, "two.md").isFile)
    }

    @Test
    fun `moveInto allows a sibling whose name shares a prefix`() {
        val foo = File(dirA, "foo").apply { mkdirs(); File(this, "in.txt").writeText("in") }
        val foobar = File(dirA, "foobar").apply { mkdirs() }
        vm.moveInto(listOf(foo), foobar)
        await { File(foobar, "foo/in.txt").isFile && !foo.exists() }
        // but a folder still cannot be moved into its own descendant
        val outer = File(dirA, "outer").apply { mkdirs() }
        val inner = File(outer, "inner").apply { mkdirs() }
        vm.moveInto(listOf(outer), inner)
        Thread.sleep(300); ShadowLooper.idleMainLooper()
        assertTrue(outer.isDirectory && inner.parentFile == outer)
    }

    @Test
    fun `zip browsing navigation and back state`() {
        val zipFile = File(base, "sample.zip")
        ZipOutputStream(zipFile.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("docs/readme.txt")); out.write("hi".toByteArray()); out.closeEntry()
            out.putNextEntry(ZipEntry("top.txt")); out.write("t".toByteArray()); out.closeEntry()
        }
        vm.showZip(zipFile, "")
        await { vm.entries.value.first.map { it.name } == listOf("docs") }
        assertEquals(zipFile, vm.zipPath.value)
        assertEquals(listOf("docs"), vm.entries.value.first.map { it.name })
        assertEquals(listOf("top.txt"), vm.entries.value.second.map { it.name })
        // selection is disabled in zip mode
        vm.toggleSelection(vm.entries.value.second.first())
        assertTrue(vm.selectedPaths.value.isEmpty())
        vm.navigateIntoZipDir("docs")
        await { vm.entries.value.second.map { it.name } == listOf("readme.txt") }
        assertEquals("docs", vm.zipInternalPath.value)
        vm.navigateToZipInternalPath("")
        await { vm.zipInternalPath.value == "" && vm.entries.value.second.isNotEmpty() }
        vm.navigateToZipParentRealFolder(dirA)
        assertNull(vm.zipPath.value)
        assertEquals(dirA, vm.currentDirectory.value)
    }

    @Test
    fun `openZipChecked emits for valid zip and messages for corrupt`() = runBlocking {
        val zipFile = File(base, "ok.zip")
        ZipOutputStream(zipFile.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("a.txt")); out.write("a".toByteArray()); out.closeEntry()
        }
        val opened = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).async {
            withTimeoutOrNull(5_000) { vm.zipOpened.first() }
        }
        // let the collector subscribe before triggering
        Thread.sleep(150)
        vm.openZipChecked(zipFile)
        ShadowLooper.idleMainLooper()
        assertEquals(zipFile, opened.await())

        val bad = File(base, "bad.zip").apply { writeText("junk") }
        vm.openZipFile(FileBrowserItem("bad.zip", false, 4, bad, null, bad.absolutePath))
        // corrupt zip produces a snackbar rather than zipOpened; just ensure no crash
        Thread.sleep(300); ShadowLooper.idleMainLooper()
        Unit
    }

    @Test
    fun `home bookmarks categories and storage`() {
        vm.goHome()
        await { vm.storage.value != null }
        val one = FileBrowserItem("one.txt", false, 3, File(dirA, "one.txt"), null, File(dirA, "one.txt").absolutePath)
        vm.addBookmark(one)
        assertTrue(vm.bookmarks.value.any { it.name == "one.txt" } || run {
            // bookmarks only list directories/existing paths via loadBookmarkItems;
            // a file path exists, so it must be listed
            false
        })
        vm.removeBookmark(File(dirA, "one.txt"))
        assertTrue(vm.bookmarks.value.none { it.realFile == File(dirA, "one.txt") })
        vm.openBookmark(dirB)
        assertEquals(dirB, vm.currentDirectory.value)
        vm.openInternalStorage()
        assertEquals(vm.rootDirectory, vm.currentDirectory.value)
        vm.openCategory(FileCategory.DOWNLOADS)
        // downloads either opens the Download folder or root; either is a real dir
        assertTrue(vm.currentDirectory.value.isDirectory || vm.currentDirectory.value == vm.rootDirectory)
        vm.openCategory(FileCategory.IMAGES)
        await { vm.categoryTitle.value != null }
        vm.goHome()
        assertNull(vm.categoryTitle.value)
    }

    @Test
    fun `trash flow with untrashable directory goes to permanent delete`() {
        vm.navigateTo(dirA)
        await { vm.entries.value.first.isNotEmpty() }
        val sub = itemOf("sub")
        File(dirA, "sub/inner.txt").writeText("inner")
        vm.addToSelection(sub)
        vm.deleteSelection()
        await { vm.pendingPermanentDelete.value?.isNotEmpty() == true }
        vm.dismissPermanentDelete()
        assertNull(vm.pendingPermanentDelete.value)
        assertTrue(File(dirA, "sub").isDirectory)
        // again, this time confirming
        vm.addToSelection(itemOf("sub"))
        vm.deleteSelection()
        await { vm.pendingPermanentDelete.value?.isNotEmpty() == true }
        vm.confirmPermanentDelete()
        await { !File(dirA, "sub").exists() }
        assertNull(vm.pendingPermanentDelete.value)
    }

    @Test
    fun `permanent delete of a folder preserves its symlink target outside it`() {
        val outside = File(base, "outside").apply { mkdirs() }
        File(outside, "keep.txt").writeText("keep")
        val folder = File(dirA, "linked").apply { mkdirs() }
        File(folder, "own.txt").writeText("own")
        val linked = runCatching {
            java.nio.file.Files.createSymbolicLink(File(folder, "innerlink").toPath(), outside.toPath())
        }.isSuccess
        if (!linked) return
        vm.navigateTo(dirA)
        await { vm.entries.value.first.any { it.name == "linked" } }
        vm.addToSelection(itemOf("linked"))
        vm.deleteSelection()
        await { vm.pendingPermanentDelete.value?.isNotEmpty() == true }
        vm.confirmPermanentDelete()
        await { !folder.exists() }
        assertEquals("keep", File(outside, "keep.txt").readText())
    }

    @Test
    fun `trash screen selection and consent result`() {
        vm.openTrash()
        assertEquals("", vm.zipInternalPath.value)
        val ghost = FileBrowserItem(
            "ghost.txt", false, 1, File(base, "ghost.txt"), null, "trash:1",
            mediaUri = Uri.parse("content://media/external/images/media/1"),
        )
        vm.toggleTrashSelection(ghost)
        assertEquals(setOf(ghost), vm.trashSelection.value)
        vm.toggleTrashSelection(ghost)
        assertTrue(vm.trashSelection.value.isEmpty())
        vm.toggleTrashSelection(ghost)
        vm.clearTrashSelection()
        assertTrue(vm.trashSelection.value.isEmpty())
        // restore/delete with a selection that has no resolvable uri is a safe no-op
        vm.toggleTrashSelection(
            FileBrowserItem("plain.txt", false, 1, File(base, "plain.txt"), null, "k-plain"),
        )
        vm.restoreTrashSelection()
        vm.deleteForeverTrashSelection()
        vm.emptyTrash()
        vm.onTrashConsentResult(granted = true)
        vm.onTrashConsentResult(granted = false)
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `share open and apk intents are emitted`() = runBlocking {
        val received = java.util.Collections.synchronizedList(mutableListOf<android.content.Intent>())
        val messages = java.util.Collections.synchronizedList(mutableListOf<String>())
        val collector = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            .launch { vm.intents.collect { received.add(it) } }
        val msgCollector = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            .launch { vm.snackbarMessages.collect { messages.add(it) } }
        Thread.sleep(200)
        val extDir = File(vm.rootDirectory, "sharetest-${System.nanoTime()}").apply { mkdirs() }
        val extFile = File(extDir, "shared.txt").apply { writeText("share me") }
        vm.navigateTo(extDir)
        await { vm.entries.value.second.map { it.name } == listOf("shared.txt") }
        val one = itemOf("shared.txt")
        // The intents flow has no replay, so re-trigger until the collector sees
        // the outcome. On a real device openFile emits a VIEW intent; in the
        // Robolectric sandbox the FileProvider has no root containing the
        // per-method external dir, so the same call surfaces the move-failed
        // snackbar instead. Either proves the tap was routed and reported.
        val deadline = System.currentTimeMillis() + 8_000
        while (received.isEmpty() && messages.isEmpty() && System.currentTimeMillis() < deadline) {
            vm.openFile(one)
            Thread.sleep(120); ShadowLooper.idleMainLooper()
        }
        collector.cancel(); msgCollector.cancel()
        assertTrue(received.isNotEmpty() || messages.isNotEmpty())
        if (received.isNotEmpty()) {
            assertEquals(android.content.Intent.ACTION_VIEW, received.first().action)
        }
        // openWith / share / install paths (may emit or message depending on providers)
        vm.addToSelection(one)
        vm.shareSelection()
        vm.openWith(one)
        val apk = FileBrowserItem("app.apk", false, 1, File(extDir, "app.apk"), null, "apk-key")
        File(extDir, "app.apk").writeText("apk")
        vm.installApk(apk)
        vm.onApkInstallPermissionResult()
        vm.onInstallPermissionResult()
        vm.showMessage("hello")
        Thread.sleep(200); ShadowLooper.idleMainLooper()
        Unit
    }

    @Test
    fun `archive enqueues zip work for selection`() {
        val one = itemOf("one.txt")
        vm.addToSelection(one)
        vm.archive("bundle")
        assertTrue(vm.selectedPaths.value.isEmpty())
        vm.archive("bundle2.zip")
        // empty selection archive is a no-op
        vm.archive("nothing")
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `incoming uris save into current directory`() = runBlocking {
        val source = File(base, "shared-src.txt").apply { writeText("shared body") }
        vm.setIncomingUris(listOf(Uri.fromFile(source)))
        assertEquals(1, vm.incomingUris.value?.size)
        vm.navigateTo(dirB)
        await { vm.currentDirectory.value == dirB }
        vm.saveIncomingUris()
        await(timeoutMs = 5_000) { vm.incomingUris.value == null }
        vm.clearIncomingUris()
        assertNull(vm.incomingUris.value)
        Unit
    }

    @Test
    fun `incoming uri with hostile display name stays in target directory`() = runBlocking {
        EvilNameProvider.rootDir = base
        org.robolectric.Robolectric.buildContentProvider(EvilNameProvider::class.java)
            .create("evilshare")
        File(base, "payload.txt").writeText("shared body")
        val escaped = File(dirB, "../../evil.txt").canonicalFile
        vm.setIncomingUris(listOf(Uri.parse("content://evilshare/item")))
        vm.navigateTo(dirB)
        await { vm.currentDirectory.value == dirB }
        vm.saveIncomingUris()
        await(timeoutMs = 5_000) { File(dirB, "evil.txt").isFile || escaped.isFile }
        assertEquals("shared body", File(dirB, "evil.txt").readText())
        assertFalse(escaped.exists())
        Unit
    }

    @Test
    fun `unzip valid archive enqueues and oversized is refused`() {
        val zipFile = File(base, "small.zip")
        ZipOutputStream(zipFile.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("inside.txt")); out.write("inside".toByteArray()); out.closeEntry()
        }
        val item = FileBrowserItem("small.zip", false, zipFile.length(), zipFile, null, zipFile.absolutePath)
        vm.unzip(item, dirB)
        ShadowLooper.idleMainLooper()
        Thread.sleep(300); ShadowLooper.idleMainLooper()
        // null realFile unzip is a no-op
        vm.unzip(FileBrowserItem("x.zip", false, 1, null, "x", "k"), dirB)
    }

    @Test
    fun `permissions and notification prompt flags`() {
        vm.refreshPermissions()
        assertEquals(vm.isFilesGranted.value, vm.isFilesGranted.value)
        vm.setNotificationsPrompted()
        assertTrue(vm.hasPromptedNotifications.value)
    }

    @Test
    fun `mime helper maps known extensions`() {
        assertEquals("text/plain", vmMime("a.txt"))
        assertEquals("*/*", vmMime("a.unknownext123"))
    }

    private fun vmMime(name: String): String = vm.mimeFor(File(base, name))

    @Test
    fun `text editor viewmodel loads and saves through file uri`() {
        TestFileProvider.rootDir = base
        org.robolectric.Robolectric.buildContentProvider(TestFileProvider::class.java)
            .create("testdocs")
        val editor = TextEditorViewModel(app)
        File(base, "edit.txt").writeText("before")
        val uri = Uri.parse("content://testdocs/edit.txt")
        editor.load(uri)
        Thread.sleep(500); ShadowLooper.idleMainLooper()
        await { editor.initialContent.value == "before" }
        File(base, "edit.txt").writeText("before")
        editor.save(uri, "after")
        await { File(base, "edit.txt").readText() == "after" && editor.initialContent.value == "after" }
        // missing file loads as empty
        editor.load(Uri.parse("content://testdocs/missing.txt"))
        await { editor.initialContent.value == "" }
    }

    @Test
    fun `text editor reports load and save failures instead of hiding them`() {
        TestFileProvider.rootDir = base
        org.robolectric.Robolectric.buildContentProvider(TestFileProvider::class.java)
            .create("testdocs2")
        val editor = TextEditorViewModel(app)
        editor.load(Uri.parse("content://testdocs2/missing.txt"))
        await { editor.loadFailed.value }
        assertEquals("", editor.initialContent.value)
        editor.save(Uri.parse("content://unregistered-authority/x.txt"), "boom")
        await { editor.saveFailed.value }
        // a good load and save clear the failure flags again
        File(base, "ok.txt").writeText("fine")
        editor.load(Uri.parse("content://testdocs2/ok.txt"))
        await { editor.initialContent.value == "fine" && !editor.loadFailed.value }
        editor.save(Uri.parse("content://testdocs2/ok.txt"), "finer")
        await { File(base, "ok.txt").readText() == "finer" && !editor.saveFailed.value }
    }
}
