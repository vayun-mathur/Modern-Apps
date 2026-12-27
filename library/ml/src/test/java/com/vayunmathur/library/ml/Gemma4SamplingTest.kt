package com.vayunmathur.library.ml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [sampleGemma4Logits]: truncation to top_k, the top_p mass cut, determinism, temperature edges.
 *
 * Pure and JVM-hosted, following the `fitAudio` internal-pure pattern: no model, no device, just
 * logits in and a token out. Every case asserts against properties of the config rather than
 * hard-coded draws, so a change of RNG keeps the suite meaningful.
 */
class Gemma4SamplingTest {

    /** Five logits, best first: token 0 dominates, token 4 is negligible. */
    private fun logits() = floatArrayOf(10f, 5f, 3f, 1f, -2f)

    @Test
    fun `greedy config returns the argmax`() {
        assertEquals(0, sampleGemma4Logits(logits(), Sampling.Greedy, step = 0))
        assertEquals(0, sampleGemma4Logits(logits(), Sampling(topK = 1), step = 0))
    }

    @Test
    fun `temperature zero is greedy whatever the truncation says`() {
        assertEquals(
            0,
            sampleGemma4Logits(logits(), Sampling(topK = 64, topP = 0.95f, temperature = 0f), 0),
        )
    }

    @Test
    fun `a fixed seed reproduces the draw`() {
        val config = Sampling.Chat.copy(seed = 42L)

        assertEquals(
            sampleGemma4Logits(logits(), config, step = 7),
            sampleGemma4Logits(logits(), config, step = 7),
        )
    }

    @Test
    fun `different steps draw independently`() {
        // Twenty draws from a flat distribution must not all agree: same seed, different steps.
        val config = Sampling(topK = 5, topP = 1.0f, temperature = 100f, seed = 1L)
        val flat = floatArrayOf(1f, 1f, 1f, 1f, 1f)
        val draws = (0 until 20).map { sampleGemma4Logits(flat, config, step = it) }.toSet()

        assertTrue(draws.size > 1, "twenty independent draws from a flat pool all agreed: $draws")
    }

    @Test
    fun `top_k 1 never leaves the argmax however hot it runs`() {
        val config = Sampling(topK = 1, topP = 1.0f, temperature = 100f, seed = 9L)

        for (step in 0 until 10) {
            assertEquals(0, sampleGemma4Logits(logits(), config, step))
        }
    }

    @Test
    fun `vanishing top_p degrades to greedy rather than an empty draw`() {
        val config = Sampling(topK = 64, topP = 0.0001f, temperature = 1f, seed = 3L)

        for (step in 0 until 10) {
            assertEquals(0, sampleGemma4Logits(logits(), config, step))
        }
    }

    @Test
    fun `top_p 1 draws from the whole pool`() {
        // Flat logits, full pool: twenty draws must reach past the first entry.
        val config = Sampling(topK = 5, topP = 1.0f, temperature = 1f, seed = 5L)
        val flat = floatArrayOf(2f, 2f, 2f, 2f, 2f)
        val draws = (0 until 20).map { sampleGemma4Logits(flat, config, step = it) }.toSet()

        assertTrue(draws.size > 1, "a full-pool draw never left token 0: $draws")
    }

    @Test
    fun `an empty vocabulary returns minus one like a failed step`() {
        assertEquals(-1, sampleGemma4Logits(floatArrayOf(), Sampling.Chat, step = 0))
    }

    @Test
    fun `a single-entry vocabulary always returns it`() {
        assertEquals(0, sampleGemma4Logits(floatArrayOf(3f), Sampling.Chat, step = 0))
    }

    @Test
    fun `top_k wider than the vocabulary keeps every token`() {
        // Must not throw or clip: k applies `in 1 until size`, so an oversized k keeps all.
        val token = sampleGemma4Logits(floatArrayOf(1f, 2f), Sampling(topK = 64), step = 0)

        assertTrue(token == 0 || token == 1, "draw outside the vocabulary: $token")
    }

    /** `[logit, id, ...]` for the [k] largest, ties by lower id, as `topKGemma4` returns them. */
    private fun candidates(logits: FloatArray, k: Int): FloatArray {
        val order = logits.indices.sortedByDescending { logits[it] }.take(k)
        return FloatArray(order.size * 2) { if (it % 2 == 0) logits[order[it / 2]] else order[it / 2].toFloat() }
    }

    @Test
    fun `sampling the native candidates draws what sampling the full logits draws`() {
        val random = kotlin.random.Random(11)
        val logits = FloatArray(4096) { (random.nextFloat() * 8f).let { v -> if (it % 97 == 0) 7.5f else v } }
        val configs = listOf(
            Sampling.Chat,
            Sampling(topK = 64, topP = 1.0f, temperature = 0.7f, seed = 3L),
            Sampling(topK = 10, topP = 0.5f, temperature = 1.3f, seed = 8L),
            Sampling.Greedy,
        )
        val native = candidates(logits, GEMMA4_TOP_K_CANDIDATES)
        for (config in configs) {
            for (step in 0 until 50) {
                assertEquals(
                    sampleGemma4Logits(logits, config, step),
                    sampleGemma4Candidates(native, config, step),
                    "$config step $step",
                )
            }
        }
    }

    @Test
    fun `NaN logits never beat finite tokens in greedy or sampled draws`() {
        val withNan = floatArrayOf(Float.NaN, 1f, 5f, Float.NaN, 2f)
        assertEquals(2, sampleGemma4Logits(withNan, Sampling.Greedy, step = 0))
        val cfg = Sampling(topK = 2, topP = 0.95f, temperature = 1f, seed = 7L)
        val sampled = sampleGemma4Logits(withNan, cfg, step = 0)
        assertTrue(sampled == 2 || sampled == 4, "expected finite top-2 token, got $sampled")
        assertEquals(-1, sampleGemma4Logits(floatArrayOf(Float.NaN, Float.NaN), Sampling.Chat, 0))
        val nanCandidates = floatArrayOf(Float.NaN, 0f, 5f, 2f, 2f, 4f)
        assertEquals(2, sampleGemma4Candidates(nanCandidates, Sampling.Greedy, step = 0))
    }

    @Test
    fun `tiny or NaN temperature stays finite and selects a valid token`() {
        val values = floatArrayOf(10f, 9f, 1f)
        val tiny = Sampling(topK = 3, topP = 0.95f, temperature = 1e-38f)
        val nanTemp = Sampling(topK = 3, topP = 0.95f, temperature = Float.NaN)
        assertEquals(0, sampleGemma4Logits(values, tiny, step = 0))
        assertEquals(0, sampleGemma4Logits(values, nanTemp, step = 0))
    }

    @Test
    fun `forbidden stop tokens are skipped when other valid tokens exist`() {
        val logits = FloatArray(120) { -10f }
        logits[106] = 15f // <turn|> highest
        logits[1] = 14f   // <eos> second
        logits[50] = 13f  // extra EOS third
        logits[42] = 12f  // first non-stop token
        val stop = Gemma4Handle.STOP
        assertEquals(42, sampleGemma4Logits(logits, Sampling.Greedy, step = 0, forbidden = stop))
        val hot = Sampling(topK = 64, topP = 0.95f, temperature = 1f, seed = 9L)
        for (step in 0 until 20) {
            val drawn = sampleGemma4Logits(logits, hot, step, forbidden = stop)
            assertTrue(drawn !in stop, "step-0 forbidden stop token drawn from logits: $drawn")
        }
        val native = candidates(logits, GEMMA4_TOP_K_CANDIDATES)
        assertEquals(42, sampleGemma4Candidates(native, Sampling.Greedy, step = 0, forbidden = stop))
        for (step in 0 until 20) {
            val drawn = sampleGemma4Candidates(native, hot, step, forbidden = stop)
            assertTrue(drawn !in stop, "step-0 forbidden stop token drawn from candidates: $drawn")
        }
    }

    @Test
    fun `forbidden falls back to unfiltered tokens when every candidate is forbidden`() {
        val onlyStop = floatArrayOf(10f, 106f, 8f, 1f)
        assertEquals(106, sampleGemma4Candidates(onlyStop, Sampling.Greedy, step = 0, forbidden = Gemma4Handle.STOP))
        val smallLogits = floatArrayOf(5f, 9f)
        assertEquals(1, sampleGemma4Logits(smallLogits, Sampling.Greedy, step = 0, forbidden = intArrayOf(0, 1)))
    }

    @Test
    fun `generation room respects sub-MAX_CONTEXT capacity tiers`() {
        assertEquals(1024, gemma4GenerationRoom(limit = 1024, position = 6520, capacity = 8192))
        assertEquals(100, gemma4GenerationRoom(limit = 1024, position = 8091, capacity = 8192))
        assertEquals(0, gemma4GenerationRoom(limit = 1024, position = 8191, capacity = 8192))
        assertEquals(0, gemma4GenerationRoom(limit = 1024, position = 8192, capacity = 8192))
        // Unknown capacity (<= 0) falls back to maxContext.
        assertEquals(1024, gemma4GenerationRoom(limit = 1024, position = 6520, capacity = -1))
    }

    @Test
    fun `leading stop guard stays active across leading whitespace until visible text appears`() {
        assertTrue(shouldGuardLeadingStop(producedCount = 0, decodedSoFar = ""))
        assertTrue(shouldGuardLeadingStop(producedCount = 1, decodedSoFar = "   \n"))
        assertTrue(shouldGuardLeadingStop(producedCount = MAX_LEADING_STOP_GUARD - 1, decodedSoFar = ""))
        assertTrue(!shouldGuardLeadingStop(producedCount = MAX_LEADING_STOP_GUARD, decodedSoFar = ""))
        assertTrue(!shouldGuardLeadingStop(producedCount = 1, decodedSoFar = "Hello"))
    }

    @Test
    fun `decode diagnostics parses native summary and formats compactly`() {
        val diag = buildDecodeDiagnostics(
            generatedTokens = 0,
            firstTokenId = -1,
            stopTokenId = 106,
            stopReason = "native_error",
            bakedPrefix = true,
            nativeRaw = "gpu=Adreno (TM) 710|dot=true|nan=true",
        )
        assertEquals("Adreno (TM) 710", diag.gpuName)
        assertTrue(diag.intDot)
        assertTrue(diag.nonFiniteLogits)
        assertEquals(
            "tokens=0, first=-1, stop=106, nan=true, reason=native_error, " +
                "gpu=Adreno (TM) 710, dot=true, prefix=true",
            diag.compactSummary(),
        )
        val packed = buildDecodeDiagnostics(
            generatedTokens = 0,
            firstTokenId = -1,
            stopTokenId = -1,
            stopReason = "stop",
            bakedPrefix = false,
            nativeRaw = "gpu=Adreno (TM) 619|dot=false|nan=false|packed=true",
        )
        assertTrue(packed.packedFp16)
        assertTrue(packed.compactSummary().contains("packed=true"))
        val deviceLost = buildDecodeDiagnostics(
            generatedTokens = 0,
            firstTokenId = -1,
            stopTokenId = -1,
            stopReason = "native_error",
            bakedPrefix = true,
            nativeRaw = "gpu=Adreno (TM) 810|dot=false|nan=false|packed=false|err=wait_for_fences ERROR_DEVICE_LOST",
        )
        assertEquals("wait_for_fences ERROR_DEVICE_LOST", deviceLost.nativeError)
        assertTrue(deviceLost.compactSummary().contains("err=wait_for_fences ERROR_DEVICE_LOST"))
    }
}
