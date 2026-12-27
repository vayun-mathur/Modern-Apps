package com.vayunmathur.books.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LaunchIntentContractTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun acceptsValidExternalContentAndFileBookUris() {
        val epubContent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    Uri.parse("content://com.android.externalstorage.documents/document/primary:Books/moby.epub"),
                    "application/epub+zip",
                )
            }
        assertNotNull(LaunchIntentContract.parse(context, epubContent))
        assertFalse(LaunchIntentContract.hasRejectedViewUri(context, epubContent))

        val cbzContent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    Uri.parse("content://org.example.files/comics/issue01.cbz"),
                    "application/vnd.comicbook+zip",
                )
            }
        assertEquals(cbzContent.data, LaunchIntentContract.parse(context, cbzContent))

        val externalFile =
            Intent(Intent.ACTION_VIEW).apply {
                data = Uri.fromFile(File("/sdcard/Download/novel.epub"))
            }
        assertNotNull(LaunchIntentContract.parse(context, externalFile))
    }

    @Test
    fun rejectsDisallowedSchemesAppPrivatePathsAndNonBookMimes() {
        val httpIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/book.epub"))
        assertNull(LaunchIntentContract.parse(context, httpIntent))
        assertTrue(LaunchIntentContract.hasRejectedViewUri(context, httpIntent))

        val ownProvider =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("content://${context.packageName}.provider/books/1.epub"),
            )
        assertNull(LaunchIntentContract.parse(context, ownProvider))

        val privateFile =
            Intent(
                Intent.ACTION_VIEW,
                Uri.fromFile(File(context.filesDir, "books/secret.epub")),
            )
        assertNull(LaunchIntentContract.parse(context, privateFile))

        val procFile = Intent(Intent.ACTION_VIEW, Uri.fromFile(File("/proc/self/environ")))
        assertNull(LaunchIntentContract.parse(context, procFile))

        val badMime =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse("content://org.example.files/doc/readme"), "text/plain")
            }
        assertNull(LaunchIntentContract.parse(context, badMime))

        val mainLauncher = Intent(Intent.ACTION_MAIN)
        assertNull(LaunchIntentContract.parse(context, mainLauncher))
        assertFalse(LaunchIntentContract.hasRejectedViewUri(context, mainLauncher))
    }
}
