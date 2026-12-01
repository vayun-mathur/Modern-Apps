package com.vayunmathur.library.ml

import com.vayunmathur.library.ml.Gemma4Handle.Companion.reuseLength
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Which leading cache positions [Gemma4Handle.generate] may keep between turns.
 *
 * A multimodal turn cannot flatten its prompt to token ids (`flat == null`), so it
 * re-feeds the whole prompt. That re-feed only starts a fresh conversation when the
 * reuse length is zero, because zero is what routes `reuseSharedCache` into its
 * reset branch. It used to return early for multimodal prompts instead, skipping
 * the reset: the re-rendered prompt was appended after the previous turn's cache
 * and the model attended over the old conversation plus a second copy of the
 * history, at shifted positions. These pin the zero, plus the text-path prefix
 * arithmetic it shares. Pure, following the `fitAudio` pattern: a `Gemma4Handle`
 * cannot be constructed on the JVM (see HandlesUnavailableTest).
 */
class Gemma4CacheReuseTest {
    @Test
    fun `a multimodal prompt reuses no cache positions`() {
        val prior = intArrayOf(11, 22, 33, 44)
        assertEquals(0, reuseLength(prior, null))
    }

    @Test
    fun `no recorded ids reuses nothing`() {
        assertEquals(0, reuseLength(null, intArrayOf(1, 2, 3)))
        assertEquals(0, reuseLength(null, null))
    }

    @Test
    fun `a shared text prefix is kept except the final token`() {
        val prior = intArrayOf(5, 6, 7, 8)
        // Identical prompts: all but the last position may stay, because the final
        // token's logits are the prediction the turn needs.
        assertEquals(3, reuseLength(prior, intArrayOf(5, 6, 7, 8)))
        assertEquals(2, reuseLength(prior, intArrayOf(5, 6, 99, 8)))
        assertEquals(0, reuseLength(prior, intArrayOf(42, 6, 7, 8)))
    }

    @Test
    fun `reuse never passes the shorter side`() {
        assertEquals(2, reuseLength(intArrayOf(1, 2), intArrayOf(1, 2, 3, 4)))
        assertEquals(0, reuseLength(intArrayOf(1), intArrayOf(1)))
    }
}
