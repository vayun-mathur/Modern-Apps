package com.vayunmathur.office.data.odf

import com.vayunmathur.library.ui.odf.OdfContentBlock
import com.vayunmathur.library.ui.odf.OdfDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression: nested <text:span> elements. ODF producers (LibreOffice etc.) nest spans
 * to layer formatting, e.g. italic inside bold. The tail after the inner span must resume
 * the outer span's formatting, and the inner text must combine both layers.
 */
class OdfNestedSpanTest {

    private val head =
        """<?xml version="1.0" encoding="UTF-8"?>""" +
            """<office:document xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" """ +
            """xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" """ +
            """xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" """ +
            """xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0" """ +
            """xmlns:xlink="http://www.w3.org/1999/xlink">"""

    private val textStyles =
        """<style:style style:name="B" style:family="text">""" +
            """<style:text-properties fo:font-weight="bold"/></style:style>""" +
            """<style:style style:name="I" style:family="text">""" +
            """<style:text-properties fo:font-style="italic"/></style:style>"""

    private fun doc(body: String): OdfDocument.TextDocument =
        OdfParser.parseTextXml(
            head +
                "<office:automatic-styles>$textStyles</office:automatic-styles>" +
                "<office:body><office:text>$body</office:text></office:body></office:document>"
        )

    private fun spansOf(d: OdfDocument.TextDocument) =
        d.content.filterIsInstance<OdfContentBlock.Paragraph>().single().paragraph.spans

    @Test
    fun nested_span_tail_resumes_outer_formatting() {
        val d = doc(
            """<text:p><text:span text:style-name="B">bold """ +
                """<text:span text:style-name="I">both</text:span> tail</text:span> plain</text:p>"""
        )
        val spans = spansOf(d)
        assertEquals(listOf("bold ", "both", " tail", " plain"), spans.map { it.text })
        assertTrue(spans[0].bold); assertFalse(spans[0].italic)
        assertTrue(spans[1].bold); assertTrue(spans[1].italic)
        assertTrue(spans[2].bold); assertFalse(spans[2].italic)
        assertFalse(spans[3].bold); assertFalse(spans[3].italic)
    }

    @Test
    fun triple_nested_span_unwinds_one_level_at_a_time() {
        val d = doc(
            """<text:p><text:span text:style-name="B">a""" +
                """<text:span text:style-name="I">b</text:span>c</text:span></text:p>"""
        )
        val spans = spansOf(d)
        assertEquals(listOf("a", "b", "c"), spans.map { it.text })
        assertTrue(spans[2].bold); assertFalse(spans[2].italic)
    }

    @Test
    fun link_inside_span_keeps_outer_formatting_and_tail_loses_href() {
        val d = doc(
            """<text:p><text:span text:style-name="B">bold """ +
                """<text:a xlink:href="https://example.com">link</text:a> tail</text:span></text:p>"""
        )
        val spans = spansOf(d)
        assertEquals(listOf("bold ", "link", " tail"), spans.map { it.text })
        assertEquals("https://example.com", spans[1].href)
        assertTrue(spans[1].bold)
        assertEquals(null, spans[2].href)
        assertTrue(spans[2].bold)
    }
}
