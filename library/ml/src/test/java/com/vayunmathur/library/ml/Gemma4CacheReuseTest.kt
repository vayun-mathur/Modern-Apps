package com.vayunmathur.library.ml

import com.vayunmathur.library.ml.Gemma4Handle.Companion.reuseLength
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Which leading cache positions [Gemma4Handle.generate] may keep between turns.
 *
 * A multimodal turn cannot flatten its prompt to token ids (`flat == null`), so
 * [reuseLength] against the whole prompt is zero and the soft tail is always
 * re-fed. Its leading text segment is matched separately ([leadingReuseLength]):
 * that is what keeps the system header from being re-prefilled after every photo
 * turn, while zero still routes `reuseSharedCache` into its reset branch when
 * nothing matches. It used to return early for multimodal prompts instead,
 * skipping the reset: the re-rendered prompt was appended after the previous
 * turn's cache and the model attended over the old conversation plus a second
 * copy of the history, at shifted positions. Pure, following the `fitAudio`
 * pattern: a `Gemma4Handle` cannot be constructed on the JVM (see
 * HandlesUnavailableTest).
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

    @Test
    fun `leading ids stop at the first soft part`() {
        val parts =
            listOf(
                Gemma4Handle.Part.Tokens(intArrayOf(1, 2, 3)),
                Gemma4Handle.Part.Tokens(intArrayOf(4, 5)),
                Gemma4Handle.Part.Image(FloatArray(Gemma4Handle.SOFT_TOKEN_WIDTH)),
                Gemma4Handle.Part.Tokens(intArrayOf(9, 9)),
            )
        assertEquals(listOf(1, 2, 3, 4, 5), leadingTokenIds(parts).toList())
        assertEquals(emptyList(), leadingTokenIds(parts.drop(2)).toList())
    }

    @Test
    fun `a multimodal head may match in full, unlike a whole prompt`() {
        val leading = intArrayOf(7, 8, 9)
        // The whole leading segment may stay: a soft part follows it, so none of it is
        // the final token whose logits the turn needs.
        assertEquals(3, leadingReuseLength(null, leading, leading))
        assertEquals(3, leadingReuseLength(leading, null, leading))
        assertEquals(2, leadingReuseLength(intArrayOf(7, 8), intArrayOf(7, 99), leading))
        assertEquals(0, leadingReuseLength(null, null, leading))
        assertEquals(0, leadingReuseLength(leading, leading, null))
    }

    private fun fakePrefixBlob(
        tokens: IntArray,
        magic: String = "GKV1",
        positions: Int = tokens.size,
        stride: Int = GEMMA4_PREFIX_BYTES_PER_POSITION,
        payloadBytes: Int = positions * stride,
        digest: ByteArray = Gemma4Handle.digest(tokens),
    ): ByteArray {
        val out = ByteArray(Gemma4Handle.HEADER + payloadBytes)
        magic.toByteArray(Charsets.US_ASCII).copyInto(out, 0)

        fun putInt(
            at: Int,
            value: Int,
        ) {
            out[at] = (value and 0xFF).toByte()
            out[at + 1] = ((value ushr 8) and 0xFF).toByte()
            out[at + 2] = ((value ushr 16) and 0xFF).toByte()
            out[at + 3] = ((value ushr 24) and 0xFF).toByte()
        }
        putInt(4, positions)
        putInt(8, stride)
        digest.copyInto(out, 12)
        return out
    }

    @Test
    fun `prefix header validation checks magic positions stride payload size and digest`() {
        val tokens = intArrayOf(2, 105, 999)
        assertEquals(null, validatePrefixHeader(fakePrefixBlob(tokens), tokens))
        kotlin.test.assertNotNull(validatePrefixHeader(ByteArray(10), tokens))
        kotlin.test.assertNotNull(validatePrefixHeader(fakePrefixBlob(tokens, magic = "BAD!"), tokens))
        kotlin.test.assertNotNull(validatePrefixHeader(fakePrefixBlob(tokens, positions = 2), tokens))
        kotlin.test.assertNotNull(validatePrefixHeader(fakePrefixBlob(tokens, stride = 4096), tokens))
        kotlin.test.assertNotNull(
            validatePrefixHeader(
                fakePrefixBlob(tokens, payloadBytes = tokens.size * GEMMA4_PREFIX_BYTES_PER_POSITION - 2),
                tokens,
            ),
        )
        kotlin.test.assertNotNull(
            validatePrefixHeader(fakePrefixBlob(tokens, digest = ByteArray(32)), tokens),
        )
    }
}
