package com.vayunmathur.recipes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PaprikaCodecTest {
    @Test
    fun roundTripsSingleGzippedPaprikaRecipe() {
        val original = StarterRecipes.ALL.first().copy(userRating = 5, userNotes = "Use wild-caught salmon")
        val gzipped = PaprikaCodec.exportSingle(original)
        assertEquals(0x1F.toByte(), gzipped[0])
        assertEquals(0x8B.toByte(), gzipped[1])

        val parsed = PaprikaCodec.parseBytes(gzipped)
        assertEquals(1, parsed.size)
        val decoded = parsed.first()
        assertEquals(original.title, decoded.title)
        assertEquals(original.servings, decoded.servings, 0.001)
        assertEquals(original.ingredients, decoded.ingredients)
        assertEquals(original.steps, decoded.steps)
        assertEquals(original.nutrition.caloriesKcal!!, decoded.nutrition.caloriesKcal!!, 0.01)
        assertEquals(original.nutrition.proteinGrams!!, decoded.nutrition.proteinGrams!!, 0.01)
        assertEquals(5, decoded.userRating)
        assertEquals("Use wild-caught salmon", decoded.userNotes)
    }

    @Test
    fun roundTripsPaprikaZipArchiveWithMultipleRecipes() {
        val batch = listOf(StarterRecipes.ALL[0], StarterRecipes.ALL[1], StarterRecipes.ALL[2])
        val zipBytes = PaprikaCodec.exportArchive(batch)
        assertEquals(0x50.toByte(), zipBytes[0])
        assertEquals(0x4B.toByte(), zipBytes[1])

        val parsed = PaprikaCodec.parseBytes(zipBytes)
        assertEquals(3, parsed.size)
        assertEquals(batch.map { it.title }, parsed.map { it.title })
    }

    @Test
    fun rejectsZipSlipTraversalEntries() {
        assertFalse(PaprikaCodec.isSafeZipEntryName("../evil.paprikarecipe"))
        assertFalse(PaprikaCodec.isSafeZipEntryName("sub/../../evil.paprikarecipe"))
        assertFalse(PaprikaCodec.isSafeZipEntryName("/etc/passwd"))
        assertFalse(PaprikaCodec.isSafeZipEntryName("C:\\evil.paprikarecipe"))
        assertFalse(PaprikaCodec.isSafeZipEntryName("foo\u0000bar.paprikarecipe"))
        assertTrue(PaprikaCodec.isSafeZipEntryName("Lemon Salmon.paprikarecipe"))

        val malicious =
            ByteArrayOutputStream()
                .apply {
                    ZipOutputStream(this).use { zip ->
                        zip.putNextEntry(ZipEntry("../../pwn.paprikarecipe"))
                        zip.write(PaprikaCodec.exportSingle(StarterRecipes.ALL.first()))
                        zip.closeEntry()
                    }
                }.toByteArray()

        val parsed = PaprikaCodec.parseBytes(malicious)
        assertTrue(parsed.isEmpty())
    }

    @Test
    fun ignoresCorruptOrEmptyInput() {
        assertTrue(PaprikaCodec.parseBytes(ByteArray(0)).isEmpty())
        assertTrue(PaprikaCodec.parseBytes("not valid".toByteArray()).isEmpty())
    }
}
