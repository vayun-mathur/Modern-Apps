package com.vayunmathur.pdf.platform

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.pdf.data.CapturedImage
import com.vayunmathur.pdf.ui.FormFieldOverlay
import com.vayunmathur.pdf.ui.SafePdfViewerState
import com.vayunmathur.pdf.ui.TextSession
import com.vayunmathur.pdf.ui.isSafeLinkUri
import com.vayunmathur.pdf.ui.searchHighlightScreenRect
import java.io.File
import java.io.FileOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfBugfixRegressionTest {

    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun searchHighlightScreenRectHasPositiveSizeAndCorrectYFlip() {
        // PDF page height 792, scale 1.0, text baseline at y=700, top at y=712.
        val pdfMatch = Rect(left = 100f, top = 700f, right = 180f, bottom = 712f)
        val screen = searchHighlightScreenRect(pdfMatch, ch = 792f, scale = 1f)
        assertEquals(100f, screen.left, 0.01f)
        assertEquals(80f, screen.top, 0.01f)
        assertEquals(180f, screen.right, 0.01f)
        assertEquals(92f, screen.bottom, 0.01f)
        assertTrue(screen.width > 0f && screen.height > 0f)
    }

    @Test
    fun isSafeLinkUriAllowsOnlySafeSchemes() {
        assertTrue(isSafeLinkUri("https://example.com/doc"))
        assertTrue(isSafeLinkUri("HTTP://EXAMPLE.COM"))
        assertTrue(isSafeLinkUri("mailto:user@example.com"))
        assertTrue(isSafeLinkUri("tel:+15551234567"))
        assertFalse(isSafeLinkUri("file:///etc/passwd"))
        assertFalse(isSafeLinkUri("content://com.example/secret"))
        assertFalse(isSafeLinkUri("intent://scan/#Intent;end"))
        assertFalse(isSafeLinkUri("javascript:alert(1)"))
        assertFalse(isSafeLinkUri(""))
    }

    @Test
    fun savePdfToUriReturnsFalseOnUnopenableTargetAndTruncatesOverwrite() = runBlocking {
        // Unopenable content URI must fail honestly, not silently return true when openFileDescriptor returns null.
        val failed = savePdfToUri(
            ctx,
            emptyList(),
            Uri.parse("content://com.nonexistent.provider/doc.pdf"),
        )
        assertFalse(failed)

        // Overwriting a larger pre-existing file must open with truncation so trailing bytes cannot survive.
        val target = File(ctx.cacheDir, "export-overwrite.pdf")
        target.writeBytes(ByteArray(256 * 1024) { 0x5A })
        savePdfToUri(ctx, emptyList(), Uri.fromFile(target))
        assertTrue(target.length() < 256 * 1024, "Expected pre-existing target file to be truncated on write")
    }

    @Test
    fun formFieldOverlayHandlesOutOfBoundsAndReversedCoordsWithoutCrashing() = runBlocking {
        val docFile = File(ctx.cacheDir, "form-oob.pdf").apply { writeBytes(minimalPdf()) }
        val doc = SafePdfDocument.open(ctx, Uri.fromFile(docFile))!!
        try {
            // y1 > pageHeight (topDp < 0), x0 < 0 (leftDp < 0), and reversed x1 < x0 / y1 < y0.
            val fields = listOf(
                SafeFormField(1L, 0, -20f, 780f, 100f, 820f, "top", "v", false),
                SafeFormField(2L, 1, 100f, 620f, 50f, 600f, "rev", "", true),
                SafeFormField(3L, 2, -10f, 800f, 120f, 850f, "choice", "A", false),
                SafeFormField(4L, 3, -5f, 790f, 90f, 830f, "sig", "", false),
            )
            rule.setContent {
                DynamicTheme {
                    FormFieldOverlay(
                        fields = fields,
                        ch = 792f,
                        scale = 1f,
                        document = doc,
                        index = 0,
                        scope = CoroutineScope(Dispatchers.Unconfined),
                        onEdited = {},
                    )
                }
            }
            rule.waitForIdle()
        } finally {
            doc.close()
        }
    }

    @Test
    fun editingExistingTextAnnotationSetsNonUndoDirtySoSaveShows() = runBlocking {
        val docFile = File(ctx.cacheDir, "text-dirty.pdf").apply { writeBytes(minimalPdf()) }
        val doc = SafePdfDocument.open(ctx, Uri.fromFile(docFile))!!
        try {
            val id = doc.addText(0, 72f, 600f, 200f, 630f, Color.BLACK, 12f, "Original")
            assertTrue(id != 0L)
            val state = SafePdfViewerState(CoroutineScope(Dispatchers.Default))
            assertFalse(state.nonUndoDirty)
            state.textSession = TextSession(0, Offset(72f, 630f), 12f, Color.BLACK, id, TextFieldValue("Updated"))
            state.commitTextAndClear(doc)
            var tries = 0
            while (!state.nonUndoDirty && tries++ < 200) delay(10)
            assertTrue(state.nonUndoDirty, "Editing an existing text annotation must set nonUndoDirty")
        } finally {
            doc.close()
        }
    }

    @Test
    fun duplicateCapturedUrisGetDistinctIds() {
        val vm = PdfViewModel(ApplicationProvider.getApplicationContext<Application>())
        val uri = Uri.parse("content://example/same.jpg")
        vm.addCapturedImage(uri)
        vm.addCapturedImage(uri)
        val imgs = vm.capturedImages.value
        assertEquals(2, imgs.size)
        assertNotEquals(imgs[0].id, imgs[1].id)
    }

    private fun minimalPdf(): ByteArray {
        val content = "BT /F1 24 Tf 100 700 Td (Hello) Tj ET"
        val objs = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
            "<< /Length ${content.length} >>\nstream\n$content\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        )
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        objs.forEachIndexed { i, body ->
            offsets.add(sb.length)
            sb.append("${i + 1} 0 obj\n$body\nendobj\n")
        }
        val xref = sb.length
        sb.append("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { sb.append(it.toString().padStart(10, '0')).append(" 00000 n \n") }
        sb.append("trailer\n<< /Size ${objs.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF")
        return sb.toString().toByteArray(Charsets.US_ASCII)
    }
}
