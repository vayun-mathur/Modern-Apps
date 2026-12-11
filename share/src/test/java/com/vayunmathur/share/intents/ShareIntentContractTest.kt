package com.vayunmathur.share.intents

import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareIntentContractTest {
    @Test
    fun `parse returns null for null or unrelated action`() {
        assertNull(ShareIntentContract.parse(null))
        assertNull(ShareIntentContract.parse(Intent(Intent.ACTION_VIEW)))
    }

    @Test
    fun `parse accepts content and file URIs on ACTION_SEND`() {
        val contentUri = "content://com.example.docs/item/1".toUri()
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, contentUri)
            }
        assertEquals(ShareIntentContract.Payload.Files(listOf(contentUri)), ShareIntentContract.parse(intent))

        val fileUri = "file:///tmp/photo.jpg".toUri()
        val fileIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, fileUri)
            }
        assertEquals(ShareIntentContract.Payload.Files(listOf(fileUri)), ShareIntentContract.parse(fileIntent))
    }

    @Test
    fun `parse rejects disallowed schemes on ACTION_SEND and ACTION_SEND_MULTIPLE`() {
        assertFalse(ShareIntentContract.isAllowedUri("https://example.com/a.txt".toUri()))
        assertFalse(ShareIntentContract.isAllowedUri("javascript:alert(1)".toUri()))
        assertFalse(ShareIntentContract.isAllowedUri("content://".toUri()))
        assertFalse(ShareIntentContract.isAllowedUri("file://".toUri()))

        val badSingle =
            Intent(Intent.ACTION_SEND).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_STREAM, "https://example.com/evil".toUri())
            }
        assertNull(ShareIntentContract.parse(badSingle))

        val goodUri = "content://com.example.docs/ok".toUri()
        val mixedMulti =
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(
                    Intent.EXTRA_STREAM,
                    arrayListOf("https://example.com/bad".toUri(), goodUri),
                )
            }
        assertEquals(ShareIntentContract.Payload.Files(listOf(goodUri)), ShareIntentContract.parse(mixedMulti))
    }

    @Test
    fun `parse caps ACTION_SEND_MULTIPLE URI count`() {
        val many = ArrayList<Uri>(ShareIntentContract.MAX_SHARED_URIS + 25)
        repeat(ShareIntentContract.MAX_SHARED_URIS + 25) { index ->
            many.add("content://com.example.docs/item/$index".toUri())
        }
        val intent =
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, many)
            }
        val parsed = ShareIntentContract.parse(intent) as ShareIntentContract.Payload.Files
        assertEquals(ShareIntentContract.MAX_SHARED_URIS, parsed.uris.size)
        assertEquals(many.first(), parsed.uris.first())
    }

    @Test
    fun `parse accepts bounded EXTRA_TEXT and rejects blank or oversized text`() {
        val okIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "hello nearby")
            }
        assertEquals(ShareIntentContract.Payload.Text("hello nearby"), ShareIntentContract.parse(okIntent))

        val blankIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "   ")
            }
        assertNull(ShareIntentContract.parse(blankIntent))

        val hugeIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "a".repeat(ShareIntentContract.MAX_SHARED_TEXT_CHARS + 1))
            }
        assertNull(ShareIntentContract.parse(hugeIntent))
        assertTrue(ShareIntentContract.isAllowedUri("content://com.example.docs/1".toUri()))
    }
}
