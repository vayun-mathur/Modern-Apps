package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.files.FileHitData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Host summarizer for `files_search_files`: pins the 10-hit cap and the
 * metadata-only rendering (name, folder label, size, modified — never a
 * full path or any content).
 */
class FilesSearchToolTest {

    private fun hit(
        name: String,
        label: String = "Download",
        size: Long? = 42L,
        modified: Long = 1_700_000_000_000L,
        dir: Boolean = false,
    ) = FileHitData(name, label, size, modified, dir)

    @Test
    fun `empty result is a typed empty line`() {
        assertEquals("No files found", summarizeFileHits(emptyList()))
    }

    @Test
    fun `summary shows name label size and modified only`() {
        val text = summarizeFileHits(listOf(hit("report.pdf")))
        assertTrue("report.pdf" in text, text)
        assertTrue("Download" in text, text)
        assertTrue("42B" in text, text)
        assertTrue("1700000000000" in text, text)
    }

    @Test
    fun `summary re-caps at 10 even if the provider over-returns`() {
        val text = summarizeFileHits((1..25).map { hit("match-$it.txt") })
        assertEquals(10, text.lines().size)
    }

    @Test
    fun `summary truncates long names and labels`() {
        val text = summarizeFileHits(listOf(hit("n".repeat(200), label = "L".repeat(100))))
        val line = text.lines().single()
        assertFalse("n".repeat(121) in line, line)
        assertFalse("L".repeat(61) in line, line)
    }
}
