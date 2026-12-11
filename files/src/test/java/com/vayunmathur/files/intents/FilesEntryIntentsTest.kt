package com.vayunmathur.files.intents

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.files.platform.FilesViewModel
import com.vayunmathur.files.platform.ShadowEnvironmentFix
import com.vayunmathur.files.platform.TextEditorViewModel
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowEnvironmentFix::class])
class FilesEntryIntentsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `text editor contract rejects app-private file uris symlinks and unsupported schemes`() {
        val secret =
            File(app.filesDir, "secret.txt").apply {
                parentFile?.mkdirs()
                writeText("private")
            }
        val cacheSecret =
            File(app.cacheDir, "cache-secret.txt").apply {
                parentFile?.mkdirs()
                writeText("cache")
            }
        val externalDir = Files.createTempDirectory("files-intent-ext-").toFile()
        try {
            val publicFile = File(externalDir, "public.txt").apply { writeText("ok") }

            assertNull(
                TextEditorIntentContract.parse(app, Intent(Intent.ACTION_VIEW, Uri.fromFile(secret))),
            )
            assertNull(
                TextEditorIntentContract.parse(app, Intent(Intent.ACTION_EDIT, Uri.fromFile(cacheSecret))),
            )
            assertNull(
                TextEditorIntentContract.parse(app, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/a.txt"))),
            )
            assertNull(
                TextEditorIntentContract.parse(app, Intent(Intent.ACTION_SEND, Uri.fromFile(publicFile))),
            )

            // Symlink outside app-private storage pointing into app-private storage must also be rejected.
            val linkToPrivate = File(externalDir, "sneaky.txt")
            val linked =
                runCatching {
                    Files.createSymbolicLink(linkToPrivate.toPath(), secret.toPath())
                }.isSuccess
            if (linked) {
                assertNull(
                    TextEditorIntentContract.parse(app, Intent(Intent.ACTION_VIEW, Uri.fromFile(linkToPrivate))),
                )
            }

            // External file:// and content:// URIs are accepted.
            assertNotNull(
                TextEditorIntentContract.parse(app, Intent(Intent.ACTION_VIEW, Uri.fromFile(publicFile))),
            )
            assertNotNull(
                TextEditorIntentContract.parse(
                    app,
                    Intent(Intent.ACTION_VIEW, Uri.parse("content://com.example.docs/note.txt")),
                ),
            )
        } finally {
            secret.delete()
            cacheSecret.delete()
            externalDir.deleteRecursively()
        }
    }

    @Test
    fun `share contract drops app-private file uris and keeps safe content uris`() {
        val privateFile =
            File(app.filesDir, "prefs.xml").apply {
                parentFile?.mkdirs()
                writeText("secret")
            }
        val safeUri = Uri.parse("content://testdocs/shared.txt")
        val multi =
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "text/plain"
                putParcelableArrayListExtra(
                    Intent.EXTRA_STREAM,
                    arrayListOf(Uri.fromFile(privateFile), safeUri, Uri.parse("http://evil.invalid/x")),
                )
            }
        try {
            assertEquals(listOf(safeUri), ShareIntoFilesIntentContract.parse(app, multi))
        } finally {
            privateFile.delete()
        }
    }

    @Test
    fun `document picker contract sanitizes title and validates mode`() {
        assertNull(DocumentPickerIntentContract.parse(Intent(Intent.ACTION_MAIN)))
        val req =
            DocumentPickerIntentContract.parse(
                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TITLE, "../../evil.txt")
                },
            )
        assertNotNull(req)
        assertEquals(PickerMode.CREATE, req.mode)
        assertEquals("evil.txt", req.initialName)
        assertEquals(listOf("text/plain"), req.mimeFilters)
    }

    @Test
    fun `text editor view model refuses app-private file uri directly`() {
        val secret =
            File(app.filesDir, "vm-secret.txt").apply {
                parentFile?.mkdirs()
                writeText("do not read")
            }
        try {
            val vm = TextEditorViewModel(app)
            vm.load(Uri.fromFile(secret))
            val deadline = System.currentTimeMillis() + 5_000
            while (!vm.loadFailed.value && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper()
                Thread.sleep(20)
            }
            assertTrue(vm.loadFailed.value)

            vm.save(Uri.fromFile(secret), "overwritten")
            val saveDeadline = System.currentTimeMillis() + 5_000
            while (!vm.saveFailed.value && System.currentTimeMillis() < saveDeadline) {
                ShadowLooper.idleMainLooper()
                Thread.sleep(20)
            }
            assertTrue(vm.saveFailed.value)
            assertEquals("do not read", secret.readText())
        } finally {
            secret.delete()
        }
    }

    @Test
    fun `files view model restores search state from saved state handle`() {
        val handle = SavedStateHandle()
        val first = FilesViewModel(app, handle)
        first.setSearchActive(true)
        first.setSearchQuery("invoice")

        val restored = FilesViewModel(app, handle)
        assertTrue(restored.isSearchActive.value)
        assertEquals("invoice", restored.searchQuery.value)
    }
}
