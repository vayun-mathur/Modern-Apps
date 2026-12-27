package com.vayunmathur.books.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CbzParserTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesNaturalSortedPagesIgnoresMacOsForksAndReadsComicInfo() {
        val cbz =
            writeZip(
                "issue1.cbz",
                mapOf(
                    "__MACOSX/._page1.jpg" to byteArrayOf(0),
                    "._hidden.png" to byteArrayOf(0),
                    "notes.txt" to "ignore me".toByteArray(),
                    "ComicInfo.xml" to
                        """
                        <ComicInfo>
                          <Series>Starlight Chronicles</Series>
                          <Number>2</Number>
                          <Writer>A. Takahashi</Writer>
                        </ComicInfo>
                        """.trimIndent().toByteArray(),
                    "page10.jpg" to byteArrayOf(10),
                    "page2.jpg" to byteArrayOf(2),
                    "page1.jpg" to byteArrayOf(1),
                    "page11.webp" to byteArrayOf(11),
                ),
            )

        val result = CbzParser.parse(cbz, fallbackTitle = "fallback")
        assertTrue("Expected Success, got $result", result is CbzParseResult.Success)
        val comic = (result as CbzParseResult.Success).comic
        assertEquals("Starlight Chronicles #2", comic.title)
        assertEquals("A. Takahashi", comic.author)
        assertEquals(
            listOf("page1.jpg", "page2.jpg", "page10.jpg", "page11.webp"),
            comic.pageEntryPaths,
        )
        assertEquals("page1.jpg", comic.coverEntryPath)
        assertArrayEquals(byteArrayOf(2), CbzParser.readPageBytes(cbz, "page2.jpg"))
    }

    @Test
    fun rejectsZipSlipAndEmptyArchives() {
        val zipSlip =
            writeZip(
                "slip.cbz",
                mapOf(
                    "../escape.jpg" to byteArrayOf(1, 2, 3),
                    "page1.jpg" to byteArrayOf(4, 5, 6),
                ),
            )
        assertTrue(CbzParser.parse(zipSlip) is CbzParseResult.Failure)

        val noImages = writeZip("textonly.cbz", mapOf("readme.txt" to "hello".toByteArray()))
        assertTrue(CbzParser.parse(noImages) is CbzParseResult.Failure)
    }

    @Test
    fun naturalSortOrdersMultiDigitRunsCorrectly() {
        val unsorted = listOf("ch10_p2.png", "ch2_p10.png", "ch2_p2.png", "ch1_p1.png", "ch2_p100.png")
        assertEquals(
            listOf("ch1_p1.png", "ch2_p2.png", "ch2_p10.png", "ch2_p100.png", "ch10_p2.png"),
            unsorted.sortedWith(NaturalSort),
        )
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
}
