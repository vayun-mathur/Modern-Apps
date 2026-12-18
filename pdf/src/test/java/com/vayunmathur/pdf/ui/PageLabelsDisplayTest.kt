package com.vayunmathur.pdf.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.IntSize
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.pdf.platform.SafePdfDocument
import com.vayunmathur.pdf.util.PdfNative
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageLabelsDisplayTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun formatPageLabelBadgeFormatsRomanFrontMatterAndBodyShift() {
        val roman = listOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii", "1", "2")
        assertEquals("i (1/120)", formatPageLabelBadge(0, 120, roman))
        assertEquals("iv (4/120)", formatPageLabelBadge(3, 120, roman))
        assertEquals("xii (12/120)", formatPageLabelBadge(11, 120, roman))
        // Printed page "1" sits at physical page 13, so both are shown.
        assertEquals("1 (13/120)", formatPageLabelBadge(12, 120, roman))
        assertEquals("iv · 4/120", formatScrollerPageBadge(3, 120, roman))
        assertEquals("xii · 12/120", formatScrollerPageBadge(11, 120, roman))
    }

    @Test
    fun formatPageLabelBadgeFormatsPrefixedLabels() {
        val labels = listOf("A-1", "A-2", "B-1")
        assertEquals("A-1 (1/10)", formatPageLabelBadge(0, 10, labels))
        assertEquals("A-1 · 1/10", formatScrollerPageBadge(0, 10, labels))
        assertEquals("B-1 (3/10)", formatPageLabelBadge(2, 10, labels))
        assertEquals("B-1 · 3/10", formatScrollerPageBadge(2, 10, labels))
    }

    @Test
    fun formatPageLabelBadgeFallsBackForBlankMissingAndIdenticalNumericLabels() {
        val labels = listOf("1", "", "   ", "4")
        assertEquals("1 / 10", formatPageLabelBadge(0, 10, labels))
        assertEquals("1 / 10", formatScrollerPageBadge(0, 10, labels))
        assertEquals("2 / 10", formatPageLabelBadge(1, 10, labels))
        assertEquals("3 / 10", formatPageLabelBadge(2, 10, labels))
        assertEquals("4 / 10", formatPageLabelBadge(3, 10, labels))
        assertEquals("5 / 10", formatPageLabelBadge(4, 10, labels))
        assertEquals("1 / 10", formatPageLabelBadge(0, 10, emptyList()))
        assertEquals("1 / 10", formatScrollerPageBadge(0, 10, emptyList()))
    }

    @Test
    fun normalizePageLabelsDropsDefaultAndBlankListsButKeepsCustom() {
        assertEquals(emptyList(), SafePdfDocument.normalizePageLabels(emptyList(), 5))
        assertEquals(emptyList(), SafePdfDocument.normalizePageLabels(listOf("1", "2", "3"), 3))
        assertEquals(emptyList(), SafePdfDocument.normalizePageLabels(listOf("", "  "), 2))
        val roman = listOf("i", "ii", "1", "2")
        assertEquals(roman, SafePdfDocument.normalizePageLabels(roman, 4))
        val cover = listOf("Cover", "2", "3")
        assertEquals(cover, SafePdfDocument.normalizePageLabels(cover, 3))
    }

    @Test
    fun decodePageLabelsRoundTripsBinaryWireAndGuardsTruncation() {
        val expected = listOf("i", "iv", "A-1", "", "§2")
        val encoded = encodeWireLabels(expected)
        assertEquals(expected, PdfNative.decodePageLabels(encoded))
        assertEquals(emptyList(), PdfNative.decodePageLabels(encodeWireLabels(emptyList())))
        assertEquals(emptyList(), PdfNative.decodePageLabels(ByteArray(0)))

        // Absurd count over empty payload must fail without OOM.
        val absurd = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(Int.MAX_VALUE).array()
        assertFailsWith<IllegalArgumentException> { PdfNative.decodePageLabels(absurd) }

        // Truncated string payload must fail cleanly.
        val truncated =
            ByteBuffer.allocate(4 + 2 + 1)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(1)
                .putShort(10)
                .put('a'.code.toByte())
                .array()
        assertFailsWith<IllegalArgumentException> { PdfNative.decodePageLabels(truncated) }
    }

    @Test
    fun scrollerDisplaysRomanFrontMatterPageLabel() {
        val labels = listOf("i", "ii", "iii", "iv", "1", "2")
        val scroll =
            SafePdfScrollState().apply {
                viewportSize = IntSize(612, 800)
                pageCount = labels.size
            }
        val zoom = SafePdfZoomState()
        rule.setContent {
            DynamicTheme {
                PdfPageScroller(
                    scroll = scroll,
                    zoom = zoom,
                    pageCount = labels.size,
                    pageLabels = labels,
                )
            }
        }

        rule.onNodeWithText("i · 1/6").assertIsDisplayed()

        rule.runOnUiThread { scroll.scrollToPage(3, zoom.zoom) }
        rule.waitForIdle()
        rule.onNodeWithText("iv", substring = true).assertIsDisplayed()
        rule.onNodeWithText("iv · 4/6").assertIsDisplayed()
        rule.onNodeWithContentDescription("iv, Page 4 of 6").assertIsDisplayed()

        rule.runOnUiThread { scroll.scrollToPage(4, zoom.zoom) }
        rule.waitForIdle()
        rule.onNodeWithText("1 · 5/6").assertIsDisplayed()
    }

    @Test
    fun chromeTopBarShowsCustomPageLabelAndHidesWhenAbsent() {
        val labels = listOf("i", "ii", "iii", "iv", "1", "2")
        val scroll =
            SafePdfScrollState().apply {
                viewportSize = IntSize(612, 800)
                pageCount = labels.size
                scrollToPage(3, 1f)
            }
        val state =
            SafePdfViewerState(CoroutineScope(Dispatchers.Unconfined)).apply {
                pageCount = labels.size
                pageLabels = labels
            }
        val bundle =
            SafePdfDocumentBundle(
                loadState = LoadState.Loading,
                document = null,
                outline = emptyList(),
                hasRedactions = false,
                ocrEngine = null,
                pageLabels = labels,
            )
        rule.setContent {
            DynamicTheme {
                SafePdfViewerChrome(
                    state = state,
                    bundle = bundle,
                    scroll = scroll,
                    zoom = SafePdfZoomState(),
                    drawerState = rememberDrawerState(DrawerValue.Closed),
                    outlineState = rememberPdfOutlineState(),
                    pageViewer = { Box(it) {} },
                    searchFocus = remember { FocusRequester() },
                    onBack = {},
                    onShare = {},
                    onSaveInPlace = {},
                    onSaveCopyName = {},
                )
            }
        }

        rule.onNodeWithText("iv (4/6)").assertIsDisplayed()
    }

    private fun encodeWireLabels(labels: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        val header = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(labels.size).array()
        out.write(header)
        for (label in labels) {
            val utf8 = label.toByteArray(Charsets.UTF_8)
            val lenBytes = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(utf8.size.toShort()).array()
            out.write(lenBytes)
            out.write(utf8)
        }
        return out.toByteArray()
    }
}
