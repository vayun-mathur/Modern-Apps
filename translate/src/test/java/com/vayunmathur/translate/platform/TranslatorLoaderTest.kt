package com.vayunmathur.translate.platform

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression tests for #842: every translator load path must terminate in
 * Ready or Failed, never sit in Loading forever.
 */
class TranslatorLoaderTest {
    @Test
    fun `already downloaded path - init attempt before download then page entry attempt reaches ready`() =
        runBlocking {
            // Init runs before the download gate: files absent, attempt fails.
            // By page entry the files are present, so the next attempt succeeds.
            var filesPresent = false
            var attempts = 0
            val loader =
                TranslatorLoader {
                    attempts++
                    filesPresent
                }
            assertFalse(loader.load())
            assertEquals(TranslatorLoadState.Failed, loader.state.value)

            filesPresent = true
            assertTrue(loader.load())
            assertEquals(TranslatorLoadState.Ready, loader.state.value)
            assertEquals(2, attempts)

            // Once ready, further attempts are no-ops.
            assertTrue(loader.load())
            assertEquals(2, attempts)
        }

    @Test
    fun `download failure path - missing model terminates in failed not loading`() =
        runBlocking {
            val loader = TranslatorLoader { false }
            assertFalse(loader.load())
            assertEquals(TranslatorLoadState.Failed, loader.state.value)
            // An explicit retry also terminates (still Failed while missing).
            assertFalse(loader.load())
            assertEquals(TranslatorLoadState.Failed, loader.state.value)
        }

    @Test
    fun `init failure path - throwing load terminates in failed and retry can reach ready`() =
        runBlocking {
            var shouldThrow = true
            val loader =
                TranslatorLoader {
                    if (shouldThrow) throw IllegalStateException("native session failed")
                    true
                }
            assertFalse(loader.load())
            assertEquals(TranslatorLoadState.Failed, loader.state.value)

            shouldThrow = false
            assertTrue(loader.load())
            assertEquals(TranslatorLoadState.Ready, loader.state.value)
        }

    @Test
    fun `concurrent loads coalesce into one attempt`() =
        runBlocking {
            var attempts = 0
            val loader =
                TranslatorLoader {
                    attempts++
                    delay(50)
                    true
                }
            val results = listOf(async { loader.load() }, async { loader.load() }).awaitAll()
            assertTrue(results.all { it })
            assertEquals(1, attempts)
            assertEquals(TranslatorLoadState.Ready, loader.state.value)
        }
}
