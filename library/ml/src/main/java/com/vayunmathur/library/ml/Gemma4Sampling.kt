package com.vayunmathur.library.ml

import kotlin.math.exp
import kotlin.random.Random

/**
 * How [Gemma4Handle.generate] picks the next token.
 *
 * Split out of [Gemma4Handle]'s companion so the handle file stays under the FileLength limit,
 * following the `Gemma4Prompt.kt` precedent. The sampler itself is pure - logits in, token out -
 * so it is tested on the JVM without a model, exactly like `fitAudio`.
 *
 * # Greedy is the default, sampling is the caller's
 *
 * [Gemma4Handle.generate] steps greedily unless a config is passed. Chat turns pass [Chat] -
 * the top_k 64 / top_p 0.95 behaviour the previous runtime had; structured extraction passes
 * nothing and stays deterministic.
 *
 * @param topK only the this-many highest logits participate; 1 is greedy. Must be >= 1.
 * @param topP the smallest set of highest-probability tokens whose mass exceeds this
 * participates; 1.0 disables the filter. Must be in (0, 1].
 * @param temperature 0 selects the argmax deterministically; otherwise logits are divided by
 * this before the softmax. Must be >= 0.
 * @param seed derivation salt for the per-step draw. The draw for step n is seeded with
 * `seed + n`, so a fixed seed reproduces a reply exactly and callers that want variety pass
 * something that moves (a timestamp, a counter).
 */
data class Sampling(
    val topK: Int = 64,
    val topP: Float = 0.95f,
    val temperature: Float = 1.0f,
    val seed: Long = 0L,
) {
    /** Preset sampling configurations: chat defaults and deterministic greedy decoding. */
    companion object {
        /**
         * The previous runtime's behaviour: top_k 64, top_p 0.95, temperature 1.
         *
         * Seed 0 is deliberate rather than a missing argument: sampling must be reproducible
         * unless a caller asks for variety by passing a seed that moves.
         */
        val Chat = Sampling()

        /** Deterministic argmax, spelling what `temperature = 0` means at the call site. */
        val Greedy = Sampling(topK = 1, topP = 1.0f, temperature = 0f)
    }
}

/**
 * One token from [logits] under [config], drawing step [step].
 *
 * Pure: the same inputs give the same token, which is what makes reply reproduction a matter of
 * keeping the seed. The per-step seed is `config.seed + step`, so two steps never share a draw
 * and two replies with the same seed agree everywhere.
 *
 * Returns -1 when [logits] is empty rather than throwing: the generate loop treats it exactly
 * like a failed native step and stops.
 */
fun sampleGemma4Logits(
    logits: FloatArray,
    config: Sampling,
    step: Int,
    forbidden: IntArray = IntArray(0),
): Int {
    if (logits.isEmpty()) return EMPTY_LOGITS_TOKEN
    if (!(config.temperature > 0f) || (config.topK <= 1 && config.topP >= 1f)) {
        return argmaxGemma4(logits, forbidden)
    }
    // Descending logit order, skipping NaNs so a NaN never sorts above finite logits, then
    // truncated to top_k first: top_p then runs over at most k entries rather than all 262,144.
    val valid = logits.indices.filter { !logits[it].isNaN() }
    if (valid.isEmpty()) return EMPTY_LOGITS_TOKEN
    val filtered = if (forbidden.isEmpty()) valid else valid.filter { it !in forbidden }.ifEmpty { valid }
    val order = filtered.sortedByDescending { logits[it] }
    val pool = if (config.topK in 1 until order.size) order.subList(0, config.topK) else order
    val weights = softmaxWeights(logits, pool, config.temperature)
    val kept = topPKept(weights, config.topP)
    return drawFromPool(pool, weights, kept, config.seed + step)
}

/** Softmax weights over [pool] in the temperature-scaled space. */
private fun softmaxWeights(
    logits: FloatArray,
    pool: List<Int>,
    temperature: Float
): DoubleArray = softmaxOver(pool.map { logits[it] }, temperature)

/** Candidates [MlNative.topKGemma4] returns per step; covers [Sampling.Chat]'s top_k. */
const val GEMMA4_TOP_K_CANDIDATES = 64

/**
 * [sampleGemma4Logits] over [MlNative.topKGemma4]'s `[logit, id, ...]` candidates, highest
 * first. Draws exactly the token [sampleGemma4Logits] would from the full logits whenever
 * `config.topK` is at most the candidate count: the pool, its weights and the draw are the same.
 */
fun sampleGemma4Candidates(
    candidates: FloatArray,
    config: Sampling,
    step: Int,
    forbidden: IntArray = IntArray(0),
): Int {
    if (candidates.size < 2) return EMPTY_LOGITS_TOKEN
    val count = candidates.size / 2
    val validLogits = ArrayList<Float>(count)
    val validIds = ArrayList<Int>(count)
    val fallbackLogits = ArrayList<Float>(count)
    val fallbackIds = ArrayList<Int>(count)
    for (i in 0 until count) {
        val logit = candidates[i * 2]
        val id = candidates[i * 2 + 1]
        if (!logit.isNaN() && id.isFinite()) {
            val tokenId = id.toInt()
            fallbackLogits.add(logit)
            fallbackIds.add(tokenId)
            if (forbidden.isEmpty() || tokenId !in forbidden) {
                validLogits.add(logit)
                validIds.add(tokenId)
            }
        }
    }
    val chosenLogits = if (validIds.isNotEmpty()) validLogits else fallbackLogits
    val chosenIds = if (validIds.isNotEmpty()) validIds else fallbackIds
    if (chosenIds.isEmpty()) return EMPTY_LOGITS_TOKEN
    if (!(config.temperature > 0f) || (config.topK <= 1 && config.topP >= 1f)) return chosenIds[0]
    val take = if (config.topK in 1 until chosenIds.size) config.topK else chosenIds.size
    val pool = chosenIds.subList(0, take)
    val weights = softmaxOver(chosenLogits.subList(0, take), config.temperature)
    val kept = topPKept(weights, config.topP)
    return drawFromPool(pool, weights, kept, config.seed + step)
}

private fun softmaxOver(values: List<Float>, temperature: Float): DoubleArray {
    var peak = Float.NEGATIVE_INFINITY
    for (value in values) {
        if (value > peak) peak = value
    }
    val mass = DoubleArray(values.size)
    if (!peak.isFinite() || !temperature.isFinite()) {
        val uniform = 1.0 / values.size
        for (at in mass.indices) mass[at] = uniform
        return mass
    }
    // Subtract `peak` BEFORE dividing by `temperature` in Double so small temperatures cannot
    // overflow `value / temperature` into `+Inf - +Inf = NaN`.
    val temp = temperature.toDouble()
    var total = 0.0
    for (at in values.indices) {
        val weight = exp((values[at].toDouble() - peak.toDouble()) / temp)
        mass[at] = weight
        total += weight
    }
    for (at in mass.indices) mass[at] /= total
    return mass
}

/**
 * The smallest head of the pool whose mass exceeds [topP]; always keeps the first entry, so a
 * vanishing top_p degrades to greedy rather than to an empty draw.
 */
private fun topPKept(weights: DoubleArray, topP: Float): Int {
    var kept = 1
    var accumulated = 0.0
    while (kept < weights.size) {
        accumulated += weights[kept - 1]
        if (accumulated >= topP) break
        kept++
    }
    return kept
}

/** Random draw over the kept head of [pool], weighted by [weights]. */
private fun drawFromPool(
    pool: List<Int>,
    weights: DoubleArray,
    kept: Int,
    seed: Long
): Int {
    var drawTotal = 0.0
    for (at in 0 until kept) drawTotal += weights[at]
    var draw = Random(seed).nextDouble() * drawTotal
    for (at in 0 until kept) {
        draw -= weights[at]
        if (draw <= 0.0) return pool[at]
    }
    return pool[kept - 1]
}

private const val EMPTY_LOGITS_TOKEN = -1

/** The most likely token, and nothing else. Shared with the temperature-0 path above. */
private fun argmaxGemma4(logits: FloatArray, forbidden: IntArray = IntArray(0)): Int {
    var best = -1
    var peak = Float.NEGATIVE_INFINITY
    var fallback = -1
    var fallbackPeak = Float.NEGATIVE_INFINITY
    for (index in logits.indices) {
        val value = logits[index]
        if (value.isNaN()) continue
        if (fallback < 0 || value > fallbackPeak) {
            fallback = index
            fallbackPeak = value
        }
        if ((forbidden.isEmpty() || index !in forbidden) && (best < 0 || value > peak)) {
            best = index
            peak = value
        }
    }
    return when {
        best >= 0 -> best
        fallback >= 0 -> fallback
        else -> EMPTY_LOGITS_TOKEN
    }
}

/**
 * Decode token budget given caller [limit], current KV [position], and allocated [capacity].
 * Uses [capacity] when known (> 0) so decoding never walks past a sub-MAX_CONTEXT tier.
 */
internal fun gemma4GenerationRoom(
    limit: Int,
    position: Int,
    capacity: Int,
    maxContext: Int = Gemma4Handle.MAX_CONTEXT,
): Int {
    val safeLimit = limit.coerceAtLeast(0)
    val effectiveCap = if (capacity > 0) minOf(capacity, maxContext) else maxContext
    val available = (effectiveCap - position.coerceAtLeast(0) - 1).coerceAtLeast(0)
    return minOf(safeLimit, available)
}

/**
 * Tokens forbidden while a reply has not yet produced any non-whitespace visible text:
 * `<pad>` (0), `<eos>` (1), `<bos>` (2), extra EOS (50), `<turn|>` (106).
 */
internal val LEADING_FORBIDDEN_TOKENS = intArrayOf(0, 1, 2, 50, 106)

/** Maximum leading tokens guarded against premature stop before visible text arrives. */
internal const val MAX_LEADING_STOP_GUARD = 8

/** Whether the decode loop should still forbid [LEADING_FORBIDDEN_TOKENS] at this step. */
internal fun shouldGuardLeadingStop(producedCount: Int, decodedSoFar: String): Boolean =
    producedCount < MAX_LEADING_STOP_GUARD && decodedSoFar.isBlank()

/**
 * Compact, non-PII diagnostic snapshot of one [Gemma4Handle.generate] run, surfaced alongside
 * "Empty reply." when recovery cannot produce text so a screenshot immediately identifies the cause.
 */
data class DecodeDiagnostics(
    val generatedTokens: Int,
    val firstTokenId: Int,
    val stopTokenId: Int,
    val nonFiniteLogits: Boolean,
    val gpuName: String,
    val intDot: Boolean,
    val bakedPrefix: Boolean,
    val stopReason: String,
    val packedFp16: Boolean = false,
    val nativeError: String? = null,
) {
    /** Compact single-line representation safe to show in UI error details (no prompt/user text). */
    fun compactSummary(): String {
        val gpu = gpuName.ifBlank { "unknown" }
        val packed = if (packedFp16) ", packed=true" else ""
        val err = nativeError?.takeIf { it.isNotBlank() }?.let { ", err=$it" }.orEmpty()
        return "tokens=$generatedTokens, first=$firstTokenId, stop=$stopTokenId, " +
            "nan=$nonFiniteLogits, reason=$stopReason, gpu=$gpu, dot=$intDot, prefix=$bakedPrefix$packed$err"
    }
}

/** Parsed native runtime status from `MlNative.gemma4Diagnostics`. */
internal data class NativeGemma4Diag(
    val gpuName: String = "unknown",
    val intDot: Boolean = false,
    val nonFinite: Boolean = false,
    val packedFp16: Boolean = false,
    val nativeError: String? = null,
)

/** Parses `gpu=...|dot=...|nan=...|packed=...|err=...` from native `gemma4Diagnostics`. */
internal fun parseNativeGemma4Diagnostics(raw: String?): NativeGemma4Diag {
    if (raw.isNullOrBlank()) return NativeGemma4Diag()
    var gpu = "unknown"
    var dot = false
    var nan = false
    var packed = false
    var err: String? = null
    for (part in raw.split('|')) {
        val eq = part.indexOf('=')
        if (eq <= 0) continue
        val key = part.substring(0, eq)
        val value = part.substring(eq + 1)
        when (key) {
            "gpu" -> if (value.isNotBlank()) gpu = value
            "dot" -> dot = value == "true"
            "nan" -> nan = value == "true"
            "packed" -> packed = value == "true"
            "err" -> if (value.isNotBlank()) err = value
        }
    }
    return NativeGemma4Diag(
        gpuName = gpu,
        intDot = dot,
        nonFinite = nan,
        packedFp16 = packed,
        nativeError = err,
    )
}

/** Assembles a [DecodeDiagnostics] from decode-loop counters and native diagnostics. */
internal fun buildDecodeDiagnostics(
    generatedTokens: Int,
    firstTokenId: Int,
    stopTokenId: Int,
    stopReason: String,
    bakedPrefix: Boolean,
    nativeRaw: String?,
): DecodeDiagnostics {
    val native = parseNativeGemma4Diagnostics(nativeRaw)
    return DecodeDiagnostics(
        generatedTokens = generatedTokens,
        firstTokenId = firstTokenId,
        stopTokenId = stopTokenId,
        nonFiniteLogits = native.nonFinite,
        gpuName = native.gpuName,
        intDot = native.intDot,
        bakedPrefix = bakedPrefix,
        stopReason = stopReason,
        packedFp16 = native.packedFp16,
        nativeError = native.nativeError,
    )
}
