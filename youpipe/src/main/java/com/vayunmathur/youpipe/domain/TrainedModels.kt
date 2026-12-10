package com.vayunmathur.youpipe.domain

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * The trained on-device models, loaded from the bundled `youpipe_ai.bin`
 * asset: one-vs-rest logistic regressions over hashed n-gram features for
 * every segment category and for clickbait, a title ranker, and a keyphrase
 * log-odds table for title generation.
 *
 * Format v3 stores a per-model hash-bucket count. Segment categories with
 * enough training data use 16384 buckets and the v3 feature set (word
 * uni/bi/tri-grams, character 4-grams, and window-context tokens for
 * position, speech rate, shouting, music tags, cue gaps, repeated phrases
 * and video duration); rare categories, clickbait and the keyphrase table
 * keep their 4096-bucket v2 weights, so their behaviour is unchanged.
 * Feature extraction here (tokenize, FNV-1a hashing, L1-normalized counts)
 * matches the trainer in `youpipe/tools/ai-train/` exactly.
 */
class TrainedModels private constructor(
    private val segmentWeights: Map<String, CategoryModel>,
    private val clickbaitModel: CategoryModel,
    private val titleWeights: FloatArray,
    private val keyphraseLogOdds: FloatArray,
    private val keyphraseBuckets: Int,
) {
    /** One logistic model: bias, firing threshold, weights, and its hash space. */
    class CategoryModel(
        val bias: Float,
        val threshold: Float,
        val weights: FloatArray,
        val buckets: Int = FEATURE_BUCKETS,
        /** True when trained with the v3 feature set (tri/char/context features). */
        val v3Features: Boolean = false,
    )

    /** Whether [category]'s model expects the v3 feature set. */
    fun usesV3Features(category: String): Boolean = segmentWeights[category]?.v3Features ?: false

    /** Raw feature strings of [text]: word uni/bi-grams, plus tri/char-grams when [v3]. */
    fun textFeatures(
        text: String,
        v3: Boolean,
    ): List<String> {
        val tokens = tokenize(text)
        val features = ArrayList<String>(tokens.size * 3)
        tokens.forEach { features += "w:$it" }
        for (i in 0 until tokens.size - 1) {
            features += "b:${tokens[i]} ${tokens[i + 1]}"
        }
        if (v3) {
            for (i in 0 until tokens.size - 2) {
                features += "t:${tokens[i]} ${tokens[i + 1]} ${tokens[i + 2]}"
            }
            for (token in tokens) {
                if (token.length >= 4) {
                    for (i in 0..token.length - 4) {
                        features += "c:${token.substring(i, i + 4)}"
                    }
                }
            }
        }
        return features
    }

    /** Hashed, normalized feature vector of [text] in [buckets] space. */
    fun features(
        text: String,
        buckets: Int = FEATURE_BUCKETS,
        v3: Boolean = false,
    ): Map<Int, Float> = hashCounts(textFeatures(text, v3), buckets, v3)

    /**
     * Hashed, normalized counts of prebuilt [featureList] in [buckets] space.
     * V2 models use L1-normalized raw counts; v3 models use log-counts
     * (1 + ln(count)) with L2 row normalization — both match the trainer.
     */
    fun hashCounts(
        featureList: List<String>,
        buckets: Int,
        v3: Boolean = false,
    ): Map<Int, Float> {
        val counts = HashMap<Int, Float>()
        for (feature in featureList) {
            val bucket = hashBucket(feature, buckets)
            counts[bucket] = (counts[bucket] ?: 0f) + 1f
        }
        if (v3) {
            val transformed = counts.mapValues { 1f + kotlin.math.ln(it.value) }
            val norm = kotlin.math.sqrt(transformed.values.sumOf { (it * it).toDouble() }).toFloat()
            val safeNorm = if (norm > 0f) norm else 1f
            return transformed.mapValues { it.value / safeNorm }
        }
        val total = counts.values.sum().takeIf { it > 0f } ?: 1f
        return counts.mapValues { it.value / total }
    }

    private fun scoreFeatures(
        model: CategoryModel,
        featureList: List<String>,
    ): Float {
        var value = model.bias
        for ((bucket, count) in hashCounts(featureList, model.buckets, model.v3Features)) {
            value += model.weights[bucket] * count
        }
        return (1.0 / (1.0 + exp(-value.toDouble()))).toFloat()
    }

    private fun score(
        model: CategoryModel,
        text: String,
    ): Float = scoreFeatures(model, textFeatures(text, model.v3Features))

    /** Trained probability that [text] belongs to segment [category]. */
    fun segmentProbability(
        category: String,
        text: String,
    ): Float = segmentWeights[category]?.let { score(it, text) } ?: 0f

    /** Trained probability of a prebuilt window [featureList] for [category]. */
    fun segmentProbability(
        category: String,
        featureList: List<String>,
    ): Float = segmentWeights[category]?.let { scoreFeatures(it, featureList) } ?: 0f

    /** The firing threshold for [category] (recalibrated on validation videos; never on the held-out test split). */
    fun segmentThreshold(category: String): Float = segmentWeights[category]?.threshold ?: 1f

    /** Trained clickbait probability of a [title]. */
    fun clickbaitProbability(title: String): Float = score(clickbaitModel, title)

    /** The trained clickbait firing threshold. */
    fun clickbaitThreshold(): Float = clickbaitModel.threshold

    /** Mean keyphrase log-odds of [text]: how DeArrow-title-like its words are. */
    fun keyphraseScore(text: String): Float {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return 0f
        return tokens
            .sumOf {
                keyphraseLogOdds[hashBucket("w:$it", keyphraseBuckets)].toDouble()
            }.toFloat() / tokens.size
    }

    /**
     * Trained title-ranker score of [title] (higher = more like a DeArrow
     * replacement). Mirrors the trainer's feature order exactly.
     */
    fun titleScore(title: String): Float {
        val letters = title.filter { it.isLetter() }
        val capsRatio =
            if (letters.isEmpty()) {
                0f
            } else {
                letters.count { it.isUpperCase() }.toFloat() / letters.length
            }
        val feats =
            floatArrayOf(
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

        /** FNV-1a bucket of [feature] in the default 4096-bucket space. */
        fun hashBucket(feature: String): Int = hashBucket(feature, FEATURE_BUCKETS)

        /** FNV-1a bucket of [feature]; identical to the trainer's hash. */
        fun hashBucket(
            feature: String,
            buckets: Int,
        ): Int {
            var hash = -3750763034362895579L
            for (ch in feature) {
                hash = hash xor ch.code.toLong()
                hash *= 1099511628211L
            }
            return ((hash and Long.MAX_VALUE) % buckets).toInt()
        }

        /** Normalized word tokens (lowercase, letters/digits, length >= 2). */
        fun tokenize(text: String): List<String> =
            text.lowercase().split(Regex("""[^a-z0-9']+""")).filter { it.length >= 2 }

        /** Parses the exported model file (v2 or v3), or null when missing/corrupt. */
        fun parse(bytes: ByteArray): TrainedModels? =
            try {
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val magic = ByteArray(4)
                buffer.get(magic)
                require(magic.decodeToString() == "YPAI")
                val version = buffer.short.toInt()
                require(version == 2 || version == 3)
                val categoryCount = buffer.short.toInt()
                require(categoryCount in 0..256)
                val segments = mutableMapOf<String, CategoryModel>()
                repeat(categoryCount) {
                    val nameLength = buffer.get().toInt() and 0xFF
                    require(nameLength in 1..buffer.remaining())
                    val nameBytes = ByteArray(nameLength)
                    buffer.get(nameBytes)
                    val buckets: Int
                    val bias: Float
                    val threshold: Float
                    if (version == 3) {
                        buckets = buffer.int
                        bias = buffer.float
                        threshold = buffer.float
                    } else {
                        buckets = FEATURE_BUCKETS
                        bias = buffer.float
                        threshold = buffer.float
                    }
                    require(buckets in 1..(buffer.remaining() / Float.SIZE_BYTES))
                    val weights = FloatArray(buckets) { buffer.float }
                    segments[nameBytes.decodeToString()] =
                        CategoryModel(
                            bias,
                            threshold,
                            weights,
                            buckets,
                            v3Features = version == 3 && buckets > FEATURE_BUCKETS,
                        )
                }
                val clickbaitBuckets: Int
                val clickbaitBias: Float
                val clickbaitThreshold: Float
                if (version == 3) {
                    clickbaitBuckets = buffer.int
                    clickbaitBias = buffer.float
                    clickbaitThreshold = buffer.float
                } else {
                    clickbaitBuckets = FEATURE_BUCKETS
                    clickbaitBias = buffer.float
                    clickbaitThreshold = buffer.float
                }
                require(clickbaitBuckets in 1..(buffer.remaining() / Float.SIZE_BYTES))
                val clickbait =
                    CategoryModel(
                        clickbaitBias,
                        clickbaitThreshold,
                        FloatArray(clickbaitBuckets) { buffer.float },
                        clickbaitBuckets,
                    )
                require(buffer.remaining() >= (TITLE_WEIGHT_COUNT + clickbaitBuckets).toLong() * Float.SIZE_BYTES)
                val titleWeights = FloatArray(TITLE_WEIGHT_COUNT) { buffer.float }
                val keyphrase = FloatArray(clickbaitBuckets) { buffer.float }
                TrainedModels(segments, clickbait, titleWeights, keyphrase, clickbaitBuckets)
            } catch (_: Exception) {
                null
            }
    }
}
