package com.vayunmathur.youpipe.domain

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * The trained on-device models, loaded from the bundled `youpipe_ai.bin`
 * asset (164 KB): one-vs-rest logistic regressions over hashed uni/bi-gram
 * features for every segment category and for clickbait, a title ranker,
 * and a keyphrase log-odds table for title generation.
 *
 * Trained offline (see `analysis/ai-train/train_models.py`): segment
 * weights on 132k caption windows from 1,094 videos labeled by SponsorBlock
 * segment overlap; clickbait on the 32k Chakrabarty headline corpus; the
 * title ranker and keyphrase table on 566 DeArrow (original → replacement)
 * title pairs. Feature extraction here (tokenize, FNV-1a hashing,
 * L1-normalized counts) matches the trainer exactly.
 */
class TrainedModels private constructor(
    private val segmentWeights: Map<String, CategoryModel>,
    private val clickbaitModel: CategoryModel,
    private val titleWeights: FloatArray,
    private val keyphraseLogOdds: FloatArray,
) {

    /** Immutable value describing category model; carries bias, threshold, weights. */
    class CategoryModel(val bias: Float, val threshold: Float, val weights: FloatArray)

    /** Hashed, L1-normalized uni/bi-gram feature vector of [text]. */
    fun features(text: String): Map<Int, Float> {
        val tokens = tokenize(text)
        val counts = HashMap<Int, Float>()
        fun add(feature: String) {
            val bucket = hashBucket(feature)
            counts[bucket] = (counts[bucket] ?: 0f) + 1f
        }
        tokens.forEach { add("w:$it") }
        for (i in 0 until tokens.size - 1) {
            add("b:${tokens[i]} ${tokens[i + 1]}")
        }
        val total = counts.values.sum().takeIf { it > 0f } ?: 1f
        return counts.mapValues { it.value / total }
    }

    private fun score(model: CategoryModel, text: String): Float {
        var value = model.bias
        for ((bucket, count) in features(text)) {
            value += model.weights[bucket] * count
        }
        return (1.0 / (1.0 + exp(-value.toDouble()))).toFloat()
    }

    /** Trained probability that [text] belongs to segment [category]. */
    fun segmentProbability(category: String, text: String): Float =
        segmentWeights[category]?.let { score(it, text) } ?: 0f

    /** The trained firing threshold for [category] (precision-tuned on held-out videos). */
    fun segmentThreshold(category: String): Float = segmentWeights[category]?.threshold ?: 1f

    /** Trained clickbait probability of a [title]. */
    fun clickbaitProbability(title: String): Float = score(clickbaitModel, title)

    /** The trained clickbait firing threshold. */
    fun clickbaitThreshold(): Float = clickbaitModel.threshold

    /** Mean keyphrase log-odds of [text]: how DeArrow-title-like its words are. */
    fun keyphraseScore(text: String): Float {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return 0f
        return tokens.sumOf { keyphraseLogOdds[hashBucket("w:$it")].toDouble() }.toFloat() / tokens.size
    }

    /**
     * Trained title-ranker score of [title] (higher = more like a DeArrow
     * replacement). Mirrors the trainer's feature order exactly.
     */
    fun titleScore(title: String): Float {
        val letters = title.filter { it.isLetter() }
        val capsRatio = if (letters.isEmpty()) {
            0f
        } else {
            letters.count { it.isUpperCase() }.toFloat() / letters.length
        }
        val feats = floatArrayOf(
            clickbaitProbability(title),
            title.length / 100f,
            title.split(Regex("""\s+""")).filter { it.isNotBlank() }.size / 20f,
            capsRatio,
            minOf(title.count { it == '!' || it == '?' }, 10) / 5f,
            if (title.any { it.isDigit() }) 1f else 0f,
            keyphraseScore(title),
        )
        var value = titleWeights[0]
        for (i in feats.indices) {
            value += titleWeights[i + 1] * feats[i]
        }
        return value
    }

    companion object {
        const val FEATURE_BUCKETS = 4096
        private const val TITLE_WEIGHT_COUNT = 8

        /** FNV-1a bucket of [feature]; identical to the trainer's hash. */
        fun hashBucket(feature: String): Int {
            var hash = -3750763034362895579L
            for (ch in feature) {
                hash = hash xor ch.code.toLong()
                hash *= 1099511628211L
            }
            return ((hash and Long.MAX_VALUE) % FEATURE_BUCKETS).toInt()
        }

        /** Normalized word tokens (lowercase, letters/digits, length >= 2). */
        fun tokenize(text: String): List<String> =
            text.lowercase().split(Regex("""[^a-z0-9']+""")).filter { it.length >= 2 }

        /** Parses the exported model file, or null when it is missing/corrupt. */
        fun parse(bytes: ByteArray): TrainedModels? = try {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4)
            buffer.get(magic)
            require(magic.decodeToString() == "YPAI")
            val version = buffer.short.toInt()
            require(version == 2)
            val categoryCount = buffer.short.toInt()
            val segments = mutableMapOf<String, CategoryModel>()
            repeat(categoryCount) {
                val nameLength = buffer.get().toInt()
                val nameBytes = ByteArray(nameLength)
                buffer.get(nameBytes)
                val bias = buffer.float
                val threshold = buffer.float
                val weights = FloatArray(FEATURE_BUCKETS) { buffer.float }
                segments[nameBytes.decodeToString()] = CategoryModel(bias, threshold, weights)
            }
            val clickbait = CategoryModel(buffer.float, buffer.float, FloatArray(FEATURE_BUCKETS) { buffer.float })
            val titleWeights = FloatArray(TITLE_WEIGHT_COUNT) { buffer.float }
            val keyphrase = FloatArray(FEATURE_BUCKETS) { buffer.float }
            TrainedModels(segments, clickbait, titleWeights, keyphrase)
        } catch (_: Exception) {
            null
        }
    }
}
