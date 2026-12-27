package com.vayunmathur.books.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XhtmlParserTest {
    @Test
    fun extractsHeadingsInlineStylesBlockquotesListsDividersAndImages() {
        val xhtml =
            """
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head>
                <title>Ignored Head Title</title>
                <style>body { color: red; }</style>
                <script>alert("ignore");</script>
              </head>
              <body>
                <h1>Main Title</h1>
                <p>Hello <b>bold</b>, <em>italic</em>, and <code>code()</code> &amp; &ldquo;quotes&rdquo;.</p>
                <blockquote>A memorable quotation.</blockquote>
                <ul>
                  <li>First bullet</li>
                  <li>Second bullet</li>
                </ul>
                <ol>
                  <li>Step one</li>
                  <li>Step two</li>
                </ol>
                <hr/>
                <img src="../images/diagram.png" alt="Diagram"/>
                <img src="../../../escape.png" alt="Unsafe"/>
              </body>
            </html>
            """.trimIndent()

        val blocks = XhtmlParser.parse(xhtml, chapterBaseDir = "OEBPS/text")
        assertEquals(9, blocks.size)

        val heading = blocks[0] as ContentBlock.Heading
        assertEquals(1, heading.level)
        assertEquals("Main Title", heading.plainText())

        val para = blocks[1] as ContentBlock.Paragraph
        assertTrue(para.runs.any { it.bold && it.text == "bold" })
        assertTrue(para.runs.any { it.italic && it.text == "italic" })
        assertTrue(para.runs.any { it.monospace && it.text == "code()" })
        assertTrue(para.plainText().contains("\u201Cquotes\u201D"))

        val quote = blocks[2] as ContentBlock.Blockquote
        assertEquals("A memorable quotation.", quote.plainText())

        val ul1 = blocks[3] as ContentBlock.ListItem
        assertEquals(false, ul1.ordered)
        assertEquals("First bullet", ul1.plainText())

        val ol2 = blocks[6] as ContentBlock.ListItem
        assertEquals(true, ol2.ordered)
        assertEquals(2, ol2.index)
        assertEquals("Step two", ol2.plainText())

        assertTrue(blocks[7] is ContentBlock.Divider)

        val img = blocks[8] as ContentBlock.Image
        assertEquals("OEBPS/images/diagram.png", img.resolvedPath)
        assertEquals("Diagram", img.altText)
    }

    @Test
    fun decodesDecimalAndHexCharacterEntities() {
        val blocks = XhtmlParser.parse("<p>Star &#9733; and Book &#x1F4D6;!</p>")
        assertEquals(1, blocks.size)
        assertEquals("Star \u2605 and Book \uD83D\uDCD6!", blocks[0].plainText())
    }
}
