package com.vayunmathur.photos.intents

import android.content.Context
import android.content.Intent
import android.content.res.XmlResourceParser
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.photos.data.PhotosPrefs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaIntentAndSecurityAuditTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val pkg = "com.vayunmathur.photos"

    @Test
    fun isSafeMediaUriAcceptsExternalContentAndRejectsUnsafeSchemes() {
        assertTrue(isSafeMediaUri("content://media/external/images/media/42".toUri(), pkg))
        assertTrue(isSafeMediaUri("content://com.example.provider/photo/1".toUri(), pkg))
        assertFalse(isSafeMediaUri(null, pkg))
        assertFalse(isSafeMediaUri("file:///data/data/$pkg/files/secure_vault/a.enc".toUri(), pkg))
        assertFalse(isSafeMediaUri("file:///sdcard/DCIM/a.jpg".toUri(), pkg))
        assertFalse(isSafeMediaUri("https://example.com/a.jpg".toUri(), pkg))
        assertFalse(isSafeMediaUri("javascript:alert(1)".toUri(), pkg))
        assertFalse(isSafeMediaUri("content://$pkg.fileprovider/share_stripped/a.jpg".toUri(), pkg))
        assertFalse(isSafeMediaUri("content:///no-authority".toUri(), pkg))
    }

    @Test
    fun validateViewIntentFiltersActionAndUri() {
        val good = Intent(Intent.ACTION_VIEW, "content://media/external/images/media/7".toUri())
        assertEquals("content://media/external/images/media/7", validateViewIntent(good, pkg)?.toString())

        val fileIntent = Intent(Intent.ACTION_VIEW, "file:///sdcard/x.jpg".toUri())
        assertNull(validateViewIntent(fileIntent, pkg))

        val wrongAction = Intent(Intent.ACTION_MAIN, "content://media/external/images/media/7".toUri())
        assertNull(validateViewIntent(wrongAction, pkg))
    }

    @Test
    fun validateEditIntentSupportsInternalPhotoIdAndSafeExternalUri() {
        val internal = Intent().putExtra("photo_id", 15L)
        assertEquals(ValidatedEditRequest(15L, null), validateEditIntent(internal, pkg))

        val external = Intent(Intent.ACTION_EDIT, "content://media/external/images/media/9".toUri())
        assertEquals(
            ValidatedEditRequest(-1L, "content://media/external/images/media/9"),
            validateEditIntent(external, pkg),
        )

        val badScheme = Intent(Intent.ACTION_EDIT, "file:///data/data/$pkg/cache/vault_view/a.jpg".toUri())
        assertNull(validateEditIntent(badScheme, pkg))

        val selfProvider = Intent(Intent.ACTION_EDIT, "content://$pkg.fileprovider/my_cache/a.jpg".toUri())
        assertNull(validateEditIntent(selfProvider, pkg))

        val empty = Intent()
        assertNull(validateEditIntent(empty, pkg))
    }

    @Test
    fun fileProviderPathsRestrictExposureToShareStrippedOnly() {
        val resId = ctx.resources.getIdentifier("file_paths", "xml", ctx.packageName)
        assertTrue(resId != 0, "file_paths.xml must resolve")
        val parser: XmlResourceParser = ctx.resources.getXml(resId)
        val entries = mutableListOf<Pair<String, String>>()
        var event = parser.eventType
        while (event != XmlResourceParser.END_DOCUMENT) {
            if (event == XmlResourceParser.START_TAG && parser.name != "paths") {
                val path = parser.getAttributeValue(null, "path").orEmpty()
                entries += parser.name to path
            }
            event = parser.next()
        }
        assertEquals(listOf("cache-path" to "share_stripped/"), entries)
        assertTrue(entries.none { it.second == "." || it.second.contains("vault") })
    }

    @Test
    fun photosPrefsClampsColumnCountBounds() = runBlocking {
        val prefs = PhotosPrefs.get(ctx)
        prefs.setColumnCount(99)
        assertEquals(PhotosPrefs.MAX_COLUMN_COUNT, prefs.getColumnCountAwait())
        prefs.setColumnCount(0)
        assertEquals(PhotosPrefs.MIN_COLUMN_COUNT, prefs.getColumnCountAwait())
        prefs.setColumnCount(PhotosPrefs.DEFAULT_COLUMN_COUNT)
        assertNotNull(prefs.getColumnCountAwait())
        Unit
    }
}
