package com.vayunmathur.web.domain

import android.content.Intent
import android.webkit.WebChromeClient
import com.vayunmathur.web.platform.FilePickerContract
import com.vayunmathur.web.platform.FilePickerRequest
import com.vayunmathur.web.platform.toFilePickerRequest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FilePickerAcceptTypesTest {

    @Test
    fun `empty null and blank accept lists fall back to wildcard`() {
        assertEquals("*/*" to null, FilePickerAcceptTypes.resolveFilePickerMimeTypes(null))
        assertEquals("*/*" to null, FilePickerAcceptTypes.resolveFilePickerMimeTypes(emptyArray()))
        assertEquals("*/*" to null, FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf("", "  ", ",")))
    }

    @Test
    fun `wildcard tokens anywhere fall back to wildcard`() {
        assertEquals("*/*" to null, FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf("*")))
        assertEquals("*/*" to null, FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf("*/*")))
        assertEquals("*/*" to null, FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf(".*")))
        assertEquals("*/*" to null, FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf("image/png", "*/*")))
    }

    @Test
    fun `pdf extension resolves to application pdf`() {
        val (primary, extra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf(".pdf"))
        assertEquals("application/pdf", primary)
        assertNull(extra)
    }

    @Test
    fun `well known web extensions resolve reliably without platform lookup`() {
        val expected = mapOf(
            ".json" to "application/json",
            ".js" to "text/javascript",
            ".md" to "text/markdown",
            ".svg" to "image/svg+xml",
            ".webp" to "image/webp",
            ".csv" to "text/csv",
            ".xml" to "application/xml",
            ".wasm" to "application/wasm",
            ".zip" to "application/zip",
        )
        for ((ext, mime) in expected) {
            val (primary, extra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf(ext))
            assertEquals(mime, primary, "extension $ext")
            assertNull(extra, "extension $ext")
        }
    }

    @Test
    fun `unknown or binary extensions fall back to wildcard so files are never grayed out`() {
        for (ext in listOf(".img", ".bin", ".hex", ".uf2", ".kdbx", ".mamaps", ".apk", ".unknownext")) {
            val (primary, extra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(
                acceptTypes = arrayOf(ext),
                extensionLookup = { if (it == "apk") "application/vnd.android.package-archive" else null },
            )
            assertEquals("*/*", primary, "extension $ext")
            assertNull(extra, "extension $ext")
        }
    }

    @Test
    fun `mixed valid and unknown extension falls back to wildcard`() {
        val (primary, extra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf(".pdf", ".img"))
        assertEquals("*/*", primary)
        assertNull(extra)
    }

    @Test
    fun `image wildcard subsumes png subtype`() {
        val (primary, extra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf("image/*,.png"))
        assertEquals("image/*", primary)
        assertNull(extra)
    }

    @Test
    fun `comma separated list resolves multiple valid types`() {
        val (primary, extra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(
            arrayOf("image/png, .jpg, .pdf"),
        )
        assertEquals("*/*", primary)
        assertContentEquals(arrayOf("image/png", "image/jpeg", "application/pdf"), extra)
    }

    @Test
    fun `octet stream alone or alongside other types falls back to wildcard`() {
        assertEquals(
            "*/*" to null,
            FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf("application/octet-stream")),
        )
        assertEquals(
            "*/*" to null,
            FilePickerAcceptTypes.resolveFilePickerMimeTypes(arrayOf("application/pdf", "application/octet-stream")),
        )
        assertEquals(
            "*/*" to null,
            FilePickerAcceptTypes.resolveFilePickerMimeTypes(
                acceptTypes = arrayOf(".custom"),
                extensionLookup = { "application/octet-stream" },
            ),
        )
    }

    @Test
    fun `multiple valid types produce wildcard primary with extra mime types`() {
        val (primary, extra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(
            arrayOf("image/*", "video/*", "application/pdf"),
        )
        assertEquals("*/*", primary)
        assertContentEquals(arrayOf("image/*", "video/*", "application/pdf"), extra)
    }

    @Test
    fun `mime parameters are stripped and platform extension lookup is used`() {
        val (primary, extra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(
            acceptTypes = arrayOf("TEXT/PLAIN; charset=utf-8"),
        )
        assertEquals("text/plain", primary)
        assertNull(extra)

        val (lookedUpPrimary, lookedUpExtra) = FilePickerAcceptTypes.resolveFilePickerMimeTypes(
            acceptTypes = arrayOf(".epub"),
            extensionLookup = { if (it == "epub") "application/epub+zip" else null },
        )
        assertEquals("application/epub+zip", lookedUpPrimary)
        assertNull(lookedUpExtra)
    }

    @Test
    fun `file chooser params maps open and open multiple modes into open document intent`() {
        fun params(modeValue: Int, types: Array<String>) = object : WebChromeClient.FileChooserParams() {
            override fun getMode(): Int = modeValue
            override fun getAcceptTypes(): Array<String> = types
            override fun isCaptureEnabled(): Boolean = false
            override fun getTitle(): CharSequence? = null
            override fun getFilenameHint(): String? = null
            override fun createIntent(): Intent = Intent(Intent.ACTION_GET_CONTENT)
        }

        val singleReq = params(WebChromeClient.FileChooserParams.MODE_OPEN, arrayOf(".pdf")).toFilePickerRequest()
        assertEquals(FilePickerRequest("application/pdf", null, allowMultiple = false), singleReq)

        val multiReq = params(
            WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE,
            arrayOf("image/png", ".pdf"),
        ).toFilePickerRequest()
        assertEquals(
            FilePickerRequest("*/*", arrayOf("image/png", "application/pdf"), allowMultiple = true),
            multiReq,
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val contract = FilePickerContract()
        val multiIntent = contract.createIntent(ctx, multiReq)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, multiIntent.action)
        assertTrue(multiIntent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals("*/*", multiIntent.type)
        assertContentEquals(arrayOf("image/png", "application/pdf"), multiIntent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
        assertTrue(multiIntent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))

        val fallbackReq = params(WebChromeClient.FileChooserParams.MODE_OPEN, arrayOf(".img")).toFilePickerRequest()
        val fallbackIntent = contract.createIntent(ctx, fallbackReq)
        assertEquals("*/*", fallbackIntent.type)
        assertNull(fallbackIntent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
        assertFalse(fallbackIntent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
    }
}
