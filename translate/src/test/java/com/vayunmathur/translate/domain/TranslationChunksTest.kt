package com.vayunmathur.translate.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranslationChunksTest {
    // --- splitTranslationChunks ---------------------------------------------

    @Test
    fun `blank input yields no chunks`() {
        assertEquals(emptyList(), splitTranslationChunks(""))
        assertEquals(emptyList(), splitTranslationChunks("   \n  "))
    }

    @Test
    fun `short text is one unchanged chunk`() {
        assertEquals(listOf("Hello world."), splitTranslationChunks("Hello world."))
        assertEquals(listOf("One. Two."), splitTranslationChunks("One. Two.", maxChars = 100))
    }

    @Test
    fun `sentences pack up to the budget and no further`() {
        val text = "Alpha bravo. Charlie delta. Echo foxtrot."
        val chunks = splitTranslationChunks(text, maxChars = 15)
        assertEquals(listOf("Alpha bravo.", "Charlie delta.", "Echo foxtrot."), chunks)
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test
    fun `long sentence splits at word boundaries not mid-word`() {
        val text = "alpha beta gamma delta epsilon"
        val chunks = splitTranslationChunks(text, maxChars = 11)
        assertEquals(listOf("alpha beta", "gamma delta", "epsilon"), chunks)
        assertTrue(chunks.all { it.length <= 11 })
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test
    fun `single over-long word is the only mid-word cut`() {
        val chunks = splitTranslationChunks("abcdefghij", maxChars = 4)
        assertEquals(listOf("abcd", "efgh", "ij"), chunks)
        assertEquals("abcdefghij", chunks.joinToString(""))
    }

    @Test
    fun `decimal point is not a sentence boundary`() {
        val chunks = splitTranslationChunks("Pi is 3.14 today. It rained.", maxChars = 18)
        assertEquals(listOf("Pi is 3.14 today.", "It rained."), chunks)
    }

    @Test
    fun `cjk terminators split without following whitespace`() {
        assertEquals(listOf("行く。 次です。"), splitTranslationChunks("行く。次です。", maxChars = 10))
        assertTrue(splitTranslationChunks("行く。次です。", maxChars = 3).all { it.length <= 3 })
    }

    @Test
    fun `paragraph is fully preserved across chunks at the default budget`() {
        // Regression for the silent-truncation bug: a whole paragraph sent in
        // one engine call came back capped, losing every later sentence.
        val text = (1..12).joinToString(" ") { "Sentence $it is here." }
        val chunks = splitTranslationChunks(text)
        assertTrue(chunks.size > 1, "paragraph must be split: $chunks")
        assertTrue(chunks.all { it.length <= MAX_TRANSLATION_CHUNK_CHARS })
        assertEquals(text, chunks.joinToString(" "))
    }

    // --- translateInChunks ----------------------------------------------------

    @Test
    fun `every chunk is translated in order and joined`() {
        val calls = mutableListOf<String>()
        val result =
            translateInChunks("One. Two.", maxChars = 5) { chunk ->
                calls += chunk
                chunk.uppercase()
            }
        assertEquals(listOf("One.", "Two."), calls)
        assertEquals("ONE. TWO.", result)
    }

    @Test
    fun `no chunk handed to the engine exceeds the budget`() {
        // With an echo engine the result must equal the input exactly: any
        // dropped, duplicated, or reordered chunk breaks the equality.
        val text = (1..20).joinToString(" ") { "Sentence number $it is here to stay." }
        val calls = mutableListOf<String>()
        val result =
            translateInChunks(text) { chunk ->
                calls += chunk
                chunk
            }
        assertTrue(calls.size > 1)
        assertTrue(calls.all { it.length <= MAX_TRANSLATION_CHUNK_CHARS })
        assertEquals(text, result)
    }

    @Test
    fun `one failed chunk fails the whole translation`() {
        val result =
            translateInChunks("One. Two.", maxChars = 5) { chunk ->
                if (chunk == "Two.") null else chunk
            }
        assertNull(result)
    }

    @Test
    fun `blank chunk results are skipped but all-blank fails closed`() {
        val result =
            translateInChunks("Hello. …", maxChars = 6) { chunk ->
                if (chunk == "…") "" else chunk
            }
        assertEquals("Hello.", result)
        assertNull(translateInChunks("Hello.") { "" })
    }

    @Test
    fun `blank input translates to blank without calling the engine`() {
        var called = false
        val result =
            translateInChunks("   ") {
                called = true
                it
            }
        assertEquals("", result)
        assertTrue(!called)
    }
}
