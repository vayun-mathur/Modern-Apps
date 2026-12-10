package com.vayunmathur.share.platform

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowContentResolver

/**
 * Regression: two outgoing URIs that share one display name (two `photo.jpg`
 * from different folders in a SEND_MULTIPLE batch, say) must stage to two
 * distinct copies. Before the fix both staged onto the same
 * `cache/share_send/<name>` file, the second copy overwrote the first, and
 * the transfer streamed the second file twice while the first never left
 * the device.
 */
@RunWith(RobolectricTestRunner::class)
class UriToTempFileDedupTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun cleanStaging(namePrefix: String) {
        File(app.cacheDir, "share_send").listFiles()
            ?.filter { it.name.startsWith(namePrefix) }
            ?.forEach { it.delete() }
    }

    @Test
    fun `two file uris with same display name stage to distinct copies`() {
        cleanStaging("dedup-photo")
        val dirA = File(app.cacheDir, "dedup-a").apply { mkdirs() }
        val dirB = File(app.cacheDir, "dedup-b").apply { mkdirs() }
        val a = File(dirA, "dedup-photo.jpg").apply { writeText("first-photo") }
        val b = File(dirB, "dedup-photo.jpg").apply { writeText("second-photo") }

        val outA = uriToTempFile(app, Uri.fromFile(a))
        val outB = uriToTempFile(app, Uri.fromFile(b))

        assertNotNull(outA)
        assertNotNull(outB)
        assertNotEquals(outA!!.absolutePath, outB!!.absolutePath)
        assertEquals("first-photo", outA.readText())
        assertEquals("second-photo", outB.readText())
        assertEquals(
            setOf("dedup-photo.jpg", "dedup-photo_1.jpg"),
            setOf(outA.name, outB.name),
        )
    }

    /** Every item reports the same display name, like two `IMG_0001.jpg` exports. */
    class SameNameProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME)
            val cursor = MatrixCursor(columns)
            cursor.addRow(Array<Any?>(columns.size) { i -> if (columns[i] == OpenableColumns.DISPLAY_NAME) "dedup-doc.txt" else -1L })
            return cursor
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            throw UnsupportedOperationException("streams are shadow-registered instead")
        override fun getType(uri: Uri): String = "text/plain"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Test
    fun `two content uris with same display name stage to distinct copies`() {
        cleanStaging("dedup-doc")
        ShadowContentResolver.registerProviderInternal(
            "com.example.dedup",
            SameNameProvider().apply { attachInfo(app, null) },
        )
        Shadows.shadowOf(app.contentResolver)
            .registerInputStream(
                Uri.parse("content://com.example.dedup/item/1"),
                ByteArrayInputStream("first-doc".toByteArray()),
            )
        Shadows.shadowOf(app.contentResolver)
            .registerInputStream(
                Uri.parse("content://com.example.dedup/item/2"),
                ByteArrayInputStream("second-doc".toByteArray()),
            )

        val outA = uriToTempFile(app, Uri.parse("content://com.example.dedup/item/1"))
        val outB = uriToTempFile(app, Uri.parse("content://com.example.dedup/item/2"))

        assertNotNull(outA)
        assertNotNull(outB)
        assertNotEquals(outA!!.absolutePath, outB!!.absolutePath)
        assertEquals("first-doc", outA.readText())
        assertEquals("second-doc", outB.readText())
    }

    @Test
    fun `single file uri still stages under its own name`() {
        cleanStaging("dedup-solo")
        val src = File(app.cacheDir, "dedup-solo.txt").apply { writeText("solo") }
        val out = uriToTempFile(app, Uri.fromFile(src))
        assertNotNull(out)
        assertEquals("dedup-solo.txt", out!!.name)
        assertEquals("solo", out.readText())
    }

    @Test
    fun `refuses private app filesDir file uri and confines dot-dot display names`() {
        val secretDir = File(app.filesDir, "received").apply { mkdirs() }
        val secret = File(secretDir, "private-secret.txt").apply { writeText("top-secret") }
        try {
            assertNull(
                "file:// URI inside filesDir must be refused",
                uriToTempFile(app, Uri.fromFile(secret)),
            )
        } finally {
            secret.delete()
        }

        // A content URI whose DISPLAY_NAME is ".." must stay confined under cacheDir/share_send.
        val stagingRoot = File(app.cacheDir, "share_send").canonicalFile
        val dotDotUri = Uri.parse("content://com.example.dotdot/item/1")
        ShadowContentResolver.registerProviderInternal(
            "com.example.dotdot",
            object : ContentProvider() {
                override fun onCreate(): Boolean = true
                override fun query(
                    uri: Uri,
                    projection: Array<out String>?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                    sortOrder: String?,
                ): Cursor = MatrixCursor(projection ?: arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
                    addRow(Array<Any?>(columnCount) { i -> if (getColumnName(i) == OpenableColumns.DISPLAY_NAME) ".." else -1L })
                }
                override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
                    throw UnsupportedOperationException()
                override fun getType(uri: Uri): String = "text/plain"
                override fun insert(uri: Uri, values: ContentValues?): Uri? = null
                override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
                override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
            }.apply { attachInfo(app, null) },
        )
        Shadows.shadowOf(app.contentResolver)
            .registerInputStream(dotDotUri, ByteArrayInputStream("safe".toByteArray()))
        val staged = uriToTempFile(app, dotDotUri)
        try {
            assertNotNull(staged)
            assertEquals(stagingRoot, staged!!.canonicalFile.parentFile)
            assertTrue(staged.name.startsWith("received_file"))
        } finally {
            staged?.delete()
        }
    }
}
