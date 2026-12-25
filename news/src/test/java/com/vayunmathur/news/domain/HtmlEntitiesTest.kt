package com.vayunmathur.news.domain

import java.nio.charset.Charset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HtmlEntitiesTest {
    @Test
    fun decodesCommonNamedTypographicAndAccentedEntities() {
        val input =
            "It&rsquo;s &ldquo;quoted&rdquo; &mdash; &ndash; &hellip; &euro;10 &pound;5 &laquo;caf&eacute;&raquo; " +
                "Espa&ntilde;a &uuml;ber &deg;C &hearts; &nbsp;end"
        val decoded = HtmlEntities.decode(input)
        assertEquals(
            "It\u2019s \u201Cquoted\u201D \u2014 \u2013 \u2026 \u20AC10 \u00A35 \u00ABcaf\u00E9\u00BB " +
                "Espa\u00F1a \u00FCber \u00B0C \u2665  end",
            decoded,
        )
    }

    @Test
    fun decodesNumericHexAndWin1252C1Entities() {
        assertEquals("\u2019 \u201C \u2014 😀", HtmlEntities.decode("&#8217; &#x201C; &#151; &#x1F600;"))
        assertEquals("\u20AC\u2018\u2019\u2026", HtmlEntities.decode("&#128;&#145;&#146;&#133;"))
    }

    @Test
    fun doubleEncodedTypographyDecodesWithoutUnescapingStructuralTags() {
        val raw = "She said &amp;ldquo;hello&amp;rdquo; &amp;mdash; &amp;#8217; &amp;nbsp;and &amp;lt;script&amp;gt;"
        val decoded = HtmlEntities.decode(raw, decodeDoubleTypography = true)
        assertTrue(decoded.contains("\u201Chello\u201D \u2014 \u2019"))
        assertTrue(decoded.contains("&lt;script&gt;"))
        assertFalse(decoded.contains("<script>"))
    }

    @Test
    fun decodesBytesFromHttpContentTypeWindows1252AndIso88591() {
        val win1252 = Charset.forName("windows-1252")
        val text = "Caf\u00E9 \u2014 \u201CHello\u201D \u20AC10"
        val bytes = text.toByteArray(win1252)
        // WHATWG maps iso-8859-1 to windows-1252 so 0x80..0x9F smart punctuation decodes cleanly.
        assertEquals(text, HtmlEntities.decodeHtmlBytes(bytes, "text/html; charset=iso-8859-1"))
        assertEquals(text, HtmlEntities.decodeHtmlBytes(bytes, "text/html; charset=windows-1252"))
    }

    @Test
    fun sniffsMetaCharsetAndHttpEquivCharsetFromHtmlHead() {
        val win1252 = Charset.forName("windows-1252")
        val html1 =
            """<html><head><meta charset="windows-1252"></head><body><p>M\u00FCnchen \u2014 caf\u00E9</p></body></html>"""
                .replace("\\u00FC", "\u00FC")
                .replace("\\u2014", "\u2014")
                .replace("\\u00E9", "\u00E9")
        val decoded1 = HtmlEntities.decodeHtmlBytes(html1.toByteArray(win1252), contentType = "text/html")
        assertTrue(decoded1.contains("M\u00FCnchen \u2014 caf\u00E9"))

        val html2 =
            """<html><head><meta http-equiv="Content-Type" content="text/html; charset=ISO-8859-1">""" +
                "</head><body><p>Espa\u00F1a</p></body></html>"
        val decoded2 = HtmlEntities.decodeHtmlBytes(html2.toByteArray(win1252), contentType = null)
        assertTrue(decoded2.contains("Espa\u00F1a"))
    }

    @Test
    fun preservesUtf8WithStrayInvalidByteAndFallsBackForPureWin1252() {
        val utf8WithStrayComment =
            "<html><body><p>Caf\u00E9 \u00E9t\u00E9 \u00FCber</p>".toByteArray(Charsets.UTF_8) +
                byteArrayOf(0x3C, 0x21, 0x2D, 0x2D, 0xF3.toByte(), 0x2D, 0x2D, 0x3E) +
                "</body></html>".toByteArray(Charsets.UTF_8)
        val decodedUtf8 = HtmlEntities.decodeHtmlBytes(utf8WithStrayComment, contentType = null)
        assertTrue(decodedUtf8.contains("Caf\u00E9 \u00E9t\u00E9 \u00FCber"))

        val win1252 = Charset.forName("windows-1252")
        val pureWin1252 =
            "<html><body><p>Caf\u00E9 \u2014 \u00E9t\u00E9 Espa\u00F1a</p></body></html>".toByteArray(
                win1252,
            )
        val decodedFallback = HtmlEntities.decodeHtmlBytes(pureWin1252, contentType = null)
        assertTrue(decodedFallback.contains("Caf\u00E9 \u2014 \u00E9t\u00E9 Espa\u00F1a"))
    }

    @Test
    fun stripsUtf8BomCleanly() {
        val bomBytes =
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "<p>Hello</p>".toByteArray(Charsets.UTF_8)
        assertEquals("<p>Hello</p>", HtmlEntities.decodeHtmlBytes(bomBytes, contentType = null))
    }
}
