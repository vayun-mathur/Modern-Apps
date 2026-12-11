package com.vayunmathur.pdf.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.pdf.Route
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class LaunchIntentContractTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun acceptsExternalContentAndPublicFileUris() {
        val contentUri = Uri.parse("content://com.android.externalstorage.documents/doc/1")
        val contentIntent = Intent(Intent.ACTION_VIEW, contentUri)
        assertNotNull(LaunchIntentContract.parse(context, contentIntent))
        assertEquals(
            Route.Viewer("content://com.android.externalstorage.documents/doc/1"),
            LaunchIntentContract.routeFor(contentIntent, context),
        )
        assertFalse(LaunchIntentContract.hasRejectedViewUri(context, contentIntent))

        val externalFile = Intent(Intent.ACTION_VIEW, Uri.parse("file:///storage/emulated/0/Download/book.pdf"))
        assertNotNull(LaunchIntentContract.parse(context, externalFile))
    }

    @Test
    fun rejectsNonViewActionsAndUnsupportedSchemes() {
        val mainWithData = Intent(Intent.ACTION_MAIN, Uri.parse("content://docs/report.pdf"))
        assertNull(LaunchIntentContract.parse(context, mainWithData))
        assertEquals(Route.Home, LaunchIntentContract.routeFor(mainWithData, context))

        val blocked =
            listOf(
                "https://example.com/a.pdf",
                "javascript:alert(1)",
                "intent://x",
                "android.resource://x/1",
            )
        for (raw in blocked) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(raw))
            assertNull(LaunchIntentContract.parse(context, intent), "should reject $raw")
            assertTrue(LaunchIntentContract.hasRejectedViewUri(context, intent), "should flag rejected $raw")
        }
    }

    @Test
    fun rejectsAppOwnedContentAuthoritiesAndBlankAuthority() {
        val blankAuth = Intent(Intent.ACTION_VIEW, Uri.parse("content:///doc.pdf"))
        assertNull(LaunchIntentContract.parse(context, blankAuth))

        val ownUri = Uri.parse("content://${context.packageName}.fileprovider/secret.pdf")
        val ownProvider = Intent(Intent.ACTION_VIEW, ownUri)
        assertNull(LaunchIntentContract.parse(context, ownProvider))
        assertTrue(LaunchIntentContract.hasRejectedViewUri(context, ownProvider))
    }

    @Test
    fun rejectsAppPrivateFileUrisAndSystemVirtualPaths() {
        val privateFiles =
            listOf(
                File(context.filesDir, "secret.pdf"),
                File(context.cacheDir, "captured.jpg"),
                File(context.filesDir.parentFile, "shared_prefs/pdf_viewer_state.xml"),
                File(context.filesDir.parentFile, "databases/app.db"),
            )
        for (file in privateFiles) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.fromFile(file))
            assertNull(LaunchIntentContract.parse(context, intent), "should reject private ${file.path}")
            assertTrue(LaunchIntentContract.hasRejectedViewUri(context, intent))
        }

        val hardcodedPrivate =
            listOf(
                "file:///data/data/com.vayunmathur.pdf/shared_prefs/pdf_viewer_state.xml",
                "file:///data/user/0/com.vayunmathur.pdf/cache/temp.pdf",
                "file:///proc/self/environ",
                "file:///sys/kernel/notes",
                "file:///dev/zero",
            )
        for (raw in hardcodedPrivate) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(raw))
            assertNull(LaunchIntentContract.parse(null, intent), "should reject $raw without context")
            assertNull(LaunchIntentContract.parse(context, intent), "should reject $raw with context")
        }
    }
}
