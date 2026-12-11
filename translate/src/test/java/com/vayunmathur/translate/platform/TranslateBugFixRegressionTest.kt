package com.vayunmathur.translate.platform

import com.vayunmathur.translate.domain.splitTranslationChunks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TranslateBugFixRegressionTest {
    @Test
    fun `TranslatorLoader clears inFlight when owner coroutine is cancelled`() =
        runBlocking {
            val gate = CompletableDeferred<Boolean>()
            var attempts = 0
            val loader =
                TranslatorLoader {
                    attempts++
                    if (attempts == 1) gate.await() else true
                }
            val first = launch { loader.load() }
            // Let first enter gate.await()
            while (attempts == 0) kotlinx.coroutines.yield()
            first.cancel()
            first.join()

            // Subsequent load must not hang on the cancelled inFlight deferred.
            assertTrue(loader.load())
            assertEquals(TranslatorLoadState.Ready, loader.state.value)
            assertEquals(2, attempts)
        }

    @Test
    fun `splitTranslationChunks never splits a UTF-16 surrogate pair across chunks`() {
        // 3 ASCII chars + 1 surrogate pair (2 UTF-16 units) -> maxChars=4 would split the pair without guard.
        val emoji = "\uD83D\uDE00"
        val input = "abc$emoji$emoji"
        val chunks = splitTranslationChunks(input, maxChars = 4)
        for (chunk in chunks) {
            assertFalse(chunk.first().isLowSurrogate(), "chunk starts with lone low surrogate: $chunk")
            assertFalse(chunk.last().isHighSurrogate(), "chunk ends with lone high surrogate: $chunk")
        }
        assertEquals(input, chunks.joinToString(""))
    }
}
