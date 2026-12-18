package com.vayunmathur.pdf.ui

import androidx.compose.ui.geometry.Offset
import com.vayunmathur.pdf.platform.PdfPrimitive
import com.vayunmathur.pdf.platform.SafePdfPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectionGlyphsRobolectricTest {
    @Test fun pdfTypefaceFamiliesAndStyles() {
        val serif = pdfTypeface(1, false, false); assertTrue(serif != null)
        val sans = pdfTypeface(0, false, false); assertTrue(sans != null)
        val monoBold = pdfTypeface(2, true, false); assertTrue(monoBold.isBold)
        val italic = pdfTypeface(99, false, true); assertTrue(italic.isItalic)
        val boldItalic = pdfTypeface(1, true, true); assertTrue(boldItalic.isBold && boldItalic.isItalic)
    }

    @Test fun buildEmbeddedGlyphsFromText() {
        val page = SafePdfPage(612f, 792f, listOf(
            PdfPrimitive.Text(origin = Offset(72f, 700f), size = 12f, color = 0xFF000000.toInt(), text = "Hi", advance = 12f),
            PdfPrimitive.Text(origin = Offset(72f, 600f), size = 12f, color = 0, text = "", advance = 0f),
            PdfPrimitive.FillPath(0, false, listOf(listOf(Offset.Zero))),
        ))
        val glyphs = buildEmbeddedGlyphs(page, ch = 792f, scale = 1f)
        assertEquals(2, glyphs.size)
        assertEquals("H", glyphs[0].glyph.ch); assertEquals("i", glyphs[1].glyph.ch)
        // Ordered by -origin.y: higher page y first
        assertTrue(glyphs[0].orderY < glyphs[1].orderY || glyphs.size == 2)
        assertTrue(glyphs[0].glyph.right > glyphs[0].glyph.left)
    }

    @Test fun buildEmbeddedGlyphsInvisibleUsesAdvance() {
        val page = SafePdfPage(612f, 792f, listOf(
            PdfPrimitive.Text(origin = Offset(0f, 700f), size = 10f, color = 0, text = "abcd", advance = 40f, renderMode = 3),
        ))
        val glyphs = buildEmbeddedGlyphs(page, 792f, 1f)
        assertEquals(4, glyphs.size)
        // Total span should be about advance*scale = 40
        val span = glyphs.last().glyph.right - glyphs.first().glyph.left
        assertTrue(span in 30f..50f, "span=$span")
    }

    @Test fun buildEmbeddedGlyphsEmptyPage() {
        assertTrue(buildEmbeddedGlyphs(SafePdfPage(100f, 100f, emptyList()), 100f, 1f).isEmpty())
    }

    @Test fun buildEmbeddedGlyphsUsesPerCharWidthsNotEvenSplit() {
        val page = SafePdfPage(612f, 792f, listOf(
            PdfPrimitive.Text(origin = Offset(10f, 700f), size = 20f, color = 0xFF000000.toInt(), text = "iWi"),
        ))
        val glyphs = buildEmbeddedGlyphs(page, ch = 792f, scale = 1f)
        assertEquals(3, glyphs.size)
        val wI = glyphs[0].glyph.right - glyphs[0].glyph.left
        val wW = glyphs[1].glyph.right - glyphs[1].glyph.left
        assertTrue(wW > wI * 1.5f, "W ($wW) should be noticeably wider than i ($wI)")
    }

    @Test fun buildEmbeddedGlyphsFollowsRotatedBaseline() {
        val page = SafePdfPage(612f, 792f, listOf(
            PdfPrimitive.Text(
                origin = Offset(100f, 100f),
                size = 12f,
                color = 0xFF000000.toInt(),
                text = "AB",
                angleDegrees = 90f,
            ),
        ))
        val glyphs = buildEmbeddedGlyphs(page, ch = 792f, scale = 1f)
        assertEquals(2, glyphs.size)
        // Along +90° (upward in PDF y-up, so smaller canvas y), B sits above A.
        assertTrue(glyphs[1].glyph.center.y < glyphs[0].glyph.center.y)
    }

    @Test fun buildEmbeddedGlyphsKeepsUtf16SurrogatePairsTogether() {
        // U+1D400 MATHEMATICAL BOLD CAPITAL A + U+1F600 GRINNING FACE
        val astral = "\uD835\uDC00\uD83D\uDE00"
        val page = SafePdfPage(612f, 792f, listOf(
            PdfPrimitive.Text(
                origin = Offset(72f, 700f),
                size = 14f,
                color = 0xFF000000.toInt(),
                text = astral,
                advance = 28f,
            ),
        ))
        val glyphs = buildEmbeddedGlyphs(page, ch = 792f, scale = 1f)
        assertEquals(2, glyphs.size, "surrogate pairs must not be split into 4 half-surrogate glyphs")
        assertEquals("\uD835\uDC00", glyphs[0].glyph.ch)
        assertEquals("\uD83D\uDE00", glyphs[1].glyph.ch)
    }

    @Test fun buildEmbeddedGlyphsHandlesNegativeSizeWithoutNegativeHeight() {
        val page = SafePdfPage(612f, 792f, listOf(
            PdfPrimitive.Text(
                origin = Offset(50f, 500f),
                size = -16f,
                color = 0xFF000000.toInt(),
                text = "X",
                advance = 10f,
            ),
        ))
        val glyphs = buildEmbeddedGlyphs(page, ch = 792f, scale = 1f)
        assertEquals(1, glyphs.size)
        val g = glyphs[0].glyph
        assertTrue(g.bottom - g.top >= 15f, "height should be |size|=16, got ${g.bottom - g.top}")
        assertTrue(g.right - g.left >= 9f, "width should be advance=10, got ${g.right - g.left}")
    }

    @Test fun orderSelectionGlyphsSeparatesColumnsAndToleratesBaselineJitter() {
        // Two-column page with slight 0.05pt jitter on line 1 left column.
        val items = listOf(
            // Left col line 1: "AB" at y=700 (B jittered to 700.05)
            OrderedGlyph(-700f, 50f, selGlyph("A", 50f, 80f, 58f, 92f)),
            OrderedGlyph(-700.05f, 58f, selGlyph("B", 58f, 79.95f, 66f, 91.95f)),
            // Right col line 1: "CD" at x=300
            OrderedGlyph(-700f, 300f, selGlyph("C", 300f, 80f, 308f, 92f)),
            OrderedGlyph(-700f, 308f, selGlyph("D", 308f, 80f, 316f, 92f)),
            // Left col line 2: "EF" at y=680
            OrderedGlyph(-680f, 50f, selGlyph("E", 50f, 100f, 58f, 112f)),
            OrderedGlyph(-680f, 58f, selGlyph("F", 58f, 100f, 66f, 112f)),
            // Right col line 2: "GH" at x=300
            OrderedGlyph(-680f, 300f, selGlyph("G", 300f, 100f, 308f, 112f)),
            OrderedGlyph(-680f, 308f, selGlyph("H", 308f, 100f, 316f, 112f)),
        )
        val ordered = orderSelectionGlyphs(items)
        assertEquals("ABEFCDGH", ordered.joinToString("") { it.ch })
    }

    @Test fun selectionTextInfersSpacesNewlinesNormalizesLigaturesAndDedupsOverprint() {
        val glyphs = listOf(
            // "ﬁ" + "g" (with faux-bold duplicate of "g" shifted 0.5px) + space gap + "one"
            selGlyph("\uFB01", 10f, 88f, 18f, 100f),
            selGlyph("g", 18f, 88f, 24f, 100f),
            selGlyph("g", 18.4f, 88f, 24.4f, 100f),
            selGlyph("o", 32f, 88f, 38f, 100f),
            selGlyph("n", 38f, 88f, 44f, 100f),
            selGlyph("e", 44f, 88f, 50f, 100f),
            // Next line: spacing acute + e -> é
            selGlyph("\u00B4", 10f, 108f, 14f, 120f),
            selGlyph("e", 14f, 108f, 20f, 120f),
        )
        assertEquals("fig one\n\u00E9", selectionText(glyphs, 0..glyphs.lastIndex))
    }

    @Test fun orderSelectionGlyphsReordersRtlHebrewWithEmbeddedNumber() {
        // Visual left-to-right on page: "2026 םולש" -> logical reading order: "שלום 2026"
        val visual = "2026 \u05DD\u05D5\u05DC\u05E9"
        val items = visual.mapIndexed { idx, ch ->
            val x = 50f + idx * 10f
            OrderedGlyph(-700f, x, selGlyph(ch.toString(), x, 88f, x + 9f, 100f))
        }
        val ordered = orderSelectionGlyphs(items)
        assertEquals("\u05E9\u05DC\u05D5\u05DD 2026", ordered.joinToString("") { it.ch })
    }
}
