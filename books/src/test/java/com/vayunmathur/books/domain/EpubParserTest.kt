package com.vayunmathur.books.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubParserTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesEpub2WithNcxTocCoverAndChapters() {
        val epub = createSampleEpub2File()

        val result = EpubParser.parseMetadata(epub)
        assertTrue("Expected Success, got $result", result is EpubParseResult.Success)
        val book = (result as EpubParseResult.Success).book
        assertEquals("Moby-Dick", book.title)
        assertEquals("Herman Melville", book.author)
        assertEquals("en", book.language)
        assertEquals("OEBPS/Images/cover.jpg", book.coverEntryPath)
        assertEquals(2, book.spine.size)
        assertEquals("Chapter 1: Loomings", book.spine[0].title)
        assertEquals(3, book.toc.size)
        assertEquals(1, book.toc[1].depth)

        val blocks = EpubParser.loadChapter(epub, book.spine[0].entryPath)
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is ContentBlock.Heading)
        assertTrue(blocks[1].plainText().contains("Ishmael"))
        assertTrue(blocks[1].plainText().contains("\u2014"))

        val hits = EpubParser.searchBook(epub, book.spine, "whale")
        assertEquals(1, hits.size)
        assertEquals(1, hits[0].chapterIndex)
        assertEquals("Chapter 2: The Carpet-Bag", hits[0].chapterTitle)
        assertTrue(hits[0].snippet.contains("whale", ignoreCase = true))
    }

    private fun createSampleEpub2File(): File =
        writeZip(
            "sample_epub2.epub",
            mapOf(
                "mimetype" to "application/epub+zip".toByteArray(),
                "META-INF/container.xml" to EPUB2_CONTAINER_XML.toByteArray(),
                "OEBPS/content.opf" to EPUB2_OPF_XML.toByteArray(),
                "OEBPS/toc.ncx" to EPUB2_NCX_XML.toByteArray(),
                "OEBPS/Images/cover.jpg" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
                "OEBPS/Text/ch1.xhtml" to EPUB2_CH1_XHTML.toByteArray(),
                "OEBPS/Text/ch2.xhtml" to EPUB2_CH2_XHTML.toByteArray(),
            ),
        )

    @Test
    fun parsesEpub3WithNavDocumentCoverPropertyAndEmbeddedImage() {
        val epub =
            writeZip(
                "sample_epub3.epub",
                mapOf(
                    "META-INF/container.xml" to
                        """
                        <container version="1.0">
                          <rootfiles><rootfile full-path="EPUB/package.opf"/></rootfiles>
                        </container>
                        """.trimIndent().toByteArray(),
                    "EPUB/package.opf" to
                        """
                        <package version="3.0">
                          <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                            <dc:title>EPUB3 Guide</dc:title>
                            <dc:creator>Ada Lovelace</dc:creator>
                          </metadata>
                          <manifest>
                            <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                            <item id="cov" href="img/cover.png" media-type="image/png" properties="cover-image"/>
                            <item id="c1" href="text/intro.xhtml" media-type="application/xhtml+xml"/>
                          </manifest>
                          <spine><itemref idref="c1"/></spine>
                        </package>
                        """.trimIndent().toByteArray(),
                    "EPUB/nav.xhtml" to
                        """
                        <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                          <body>
                            <nav epub:type="toc">
                              <ol>
                                <li><a href="text/intro.xhtml">Introduction</a></li>
                              </ol>
                            </nav>
                          </body>
                        </html>
                        """.trimIndent().toByteArray(),
                    "EPUB/img/cover.png" to byteArrayOf(1, 2, 3, 4),
                    "EPUB/text/intro.xhtml" to
                        """
                        <html><body>
                          <h1>Welcome</h1>
                          <img src="../img/cover.png" alt="Cover illustration"/>
                        </body></html>
                        """.trimIndent().toByteArray(),
                ),
            )

        val result = EpubParser.parseMetadata(epub) as EpubParseResult.Success
        assertEquals("EPUB3 Guide", result.book.title)
        assertEquals("Ada Lovelace", result.book.author)
        assertEquals("EPUB/img/cover.png", result.book.coverEntryPath)
        assertEquals(1, result.book.toc.size)
        assertEquals("Introduction", result.book.toc[0].title)

        val blocks = EpubParser.loadChapter(epub, result.book.spine[0].entryPath)
        val imageBlock = blocks.filterIsInstance<ContentBlock.Image>().single()
        assertEquals("EPUB/img/cover.png", imageBlock.resolvedPath)
        assertEquals("Cover illustration", imageBlock.altText)
        assertNotNull(EpubParser.extractEntryBytes(epub, imageBlock.resolvedPath))
    }

    @Test
    fun rejectsZipSlipArchiveEntries() {
        val malicious =
            writeZip(
                "zipslip.epub",
                mapOf(
                    "../evil.txt" to "escaped".toByteArray(StandardCharsets.UTF_8),
                    "META-INF/container.xml" to "<container/>".toByteArray(),
                ),
            )
        val result = EpubParser.parseMetadata(malicious)
        assertTrue("Expected Failure on ZIP-slip entry", result is EpubParseResult.Failure)
        assertNull(ZipSafety.sanitizeZipEntryPath("../secret.txt"))
        assertNull(ZipSafety.sanitizeZipEntryPath("/etc/passwd"))
        assertNull(ZipSafety.sanitizeZipEntryPath("C:\\Windows\\win.ini"))
        assertNull(ZipSafety.resolveRelativePath("OEBPS/Text", "../../../etc/passwd"))
        assertEquals("OEBPS/Images/pic.png", ZipSafety.resolveRelativePath("OEBPS/Text", "../Images/pic.png#fig1"))
    }

    @Test
    fun rejectsCorruptAndMissingFilesGracefully() {
        val missing = File(tempFolder.root, "does-not-exist.epub")
        assertTrue(EpubParser.parseMetadata(missing) is EpubParseResult.Failure)

        val garbage = tempFolder.newFile("corrupt.epub")
        garbage.writeText("not a zip archive at all")
        assertTrue(EpubParser.parseMetadata(garbage) is EpubParseResult.Failure)
    }

    private fun writeZip(
        name: String,
        entries: Map<String, ByteArray>,
    ): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            entries.forEach { (entryName, data) ->
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return file
    }

    private companion object {
        private val EPUB2_CONTAINER_XML =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
            """.trimIndent()

        private val EPUB2_OPF_XML =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Moby-Dick</dc:title>
                <dc:creator>Herman Melville</dc:creator>
                <dc:language>en</dc:language>
                <meta name="cover" content="cover-img"/>
              </metadata>
              <manifest>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="cover-img" href="Images/cover.jpg" media-type="image/jpeg"/>
                <item id="ch1" href="Text/ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="ch2" href="Text/ch2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine toc="ncx">
                <itemref idref="ch1"/>
                <itemref idref="ch2"/>
              </spine>
            </package>
            """.trimIndent()

        private val EPUB2_NCX_XML =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/">
              <navMap>
                <navPoint id="p1" playOrder="1">
                  <navLabel><text>Chapter 1: Loomings</text></navLabel>
                  <content src="Text/ch1.xhtml#start"/>
                  <navPoint id="p1a" playOrder="2">
                    <navLabel><text>Section 1.1</text></navLabel>
                    <content src="Text/ch1.xhtml#sub"/>
                  </navPoint>
                </navPoint>
                <navPoint id="p2" playOrder="3">
                  <navLabel><text>Chapter 2: The Carpet-Bag</text></navLabel>
                  <content src="Text/ch2.xhtml"/>
                </navPoint>
              </navMap>
            </ncx>
            """.trimIndent()

        private val EPUB2_CH1_XHTML =
            """
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head><title>Loomings</title></head>
              <body>
                <h1>Loomings</h1>
                <p>Call me <em>Ishmael</em>. Some years ago&mdash;never mind how long precisely.</p>
              </body>
            </html>
            """.trimIndent()

        private val EPUB2_CH2_XHTML =
            """
            <html xmlns="http://www.w3.org/1999/xhtml">
              <body>
                <h2>The Carpet-Bag</h2>
                <p>I stuffed a shirt or two into my old carpet-bag and saw the great whale.</p>
              </body>
            </html>
            """.trimIndent()
    }
}
