package com.vayunmathur.youpipe.domain

import kotlin.math.exp

/**
 * A tiny on-device linear text classifier: hashed word uni/bi-gram features
 * scored by per-category logistic-regression weights, sigmoid-squashed to a
 * probability. The whole model is the lexicon below (a few hundred phrase
 * weights, kilobytes in the APK) — no runtime, no native library, no
 * download, and inference is a map lookup per n-gram.
 *
 * The weights are lexicon-initialized, not trained on a labeled corpus:
 * each category lists the phrases that discriminate it in spoken sponsor /
 * self-promo / interaction / intro / outro speech, with hand-set strengths.
 * That is the honest limit of a model that must ship in the APK with no
 * training pipeline; the architecture (hashed n-grams + linear weights) is
 * the standard tiny-classifier shape, so retraining later only replaces the
 * weight tables.
 */
object TinyTextClassifier {

    /** Feature-space size for the hash trick; collisions are harmless at this scale. */
    const val FEATURE_BUCKETS = 4096

    private fun hash(feature: String): Int {
        // FNV-1a, stable across devices and runs (String.hashCode would also
        // do, but an explicit hash keeps the model identical if the seed of a
        // future runtime changes).
        var hash = -3750763034362895579L // FNV offset basis (as signed bits)
        for (ch in feature) {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L // FNV prime
        }
        return ((hash and Long.MAX_VALUE) % FEATURE_BUCKETS).toInt()
    }

    /** Normalized word tokens of [text] (lowercase, letters/digits, length >= 2). */
    fun tokenize(text: String): List<String> =
        text.lowercase().split(Regex("""[^a-z0-9']+""")).filter { it.length >= 2 }

    /** Hashed uni/bi-gram feature counts of [text]. */
    fun features(text: String): Map<Int, Float> {
        val tokens = tokenize(text)
        val counts = HashMap<Int, Float>()
        fun add(feature: String) {
            val bucket = hash(feature)
            counts[bucket] = (counts[bucket] ?: 0f) + 1f
        }
        tokens.forEach { add("w:$it") }
        for (i in 0 until tokens.size - 1) {
            add("b:${tokens[i]} ${tokens[i + 1]}")
        }
        return counts
    }

    /**
     * Per-category phrase weights. Keys are normalized phrases (as [tokenize]
     * would produce them, joined by spaces); a phrase contributes its weight
     * once per occurrence, matched on the token stream so punctuation and
     * casing never matter.
     */
    private val lexicon: Map<String, List<Pair<String, Float>>> = mapOf(
        AiCategories.SPONSOR to listOf(
            "sponsored by" to 3.0f, "this video is sponsored" to 3.5f,
            "thanks to our sponsor" to 3.5f, "thank you to our sponsor" to 3.5f,
            "our sponsor" to 2.2f, "sponsor of today's video" to 3.2f,
            "use code" to 2.6f, "use my code" to 2.8f, "promo code" to 2.6f,
            "discount code" to 2.4f, "link in the description" to 1.4f,
            "link below" to 1.0f, "check out the link" to 1.6f,
            "percent off" to 2.2f, "free trial" to 1.8f,
            "sign up with" to 1.6f, "go to" to 0.5f, "dot com slash" to 2.4f,
            "dot com" to 1.6f, "they are offering" to 1.6f,
            "vpn" to 0.9f, "meal kit" to 1.8f, "mattress" to 1.2f,
            "squarespace" to 3.0f, "nordvpn" to 3.0f, "expressvpn" to 3.0f,
            "surfshark" to 3.0f, "skillshare" to 3.0f, "brilliant" to 1.4f,
            "audible" to 2.4f, "raid shadow legends" to 3.0f, "established titles" to 2.4f,
            "ground news" to 2.6f, "incogni" to 3.0f, "factor" to 0.8f,
            "hello fresh" to 2.8f, "hellofresh" to 2.8f, "athletic greens" to 2.8f,
            "ag1" to 2.0f, "manscaped" to 3.0f, "ridge wallet" to 2.8f,
            "nebula" to 1.6f, "curiosity stream" to 2.2f,
        ),
        AiCategories.SELFPROMO to listOf(
            "my merch" to 2.8f, "merch store" to 2.6f, "my patreon" to 2.8f,
            "patreon" to 2.0f, "my channel" to 1.2f, "my second channel" to 2.4f,
            "my podcast" to 2.2f, "my book" to 2.2f, "my course" to 2.4f,
            "check out my" to 2.0f, "join my discord" to 2.2f, "my discord" to 1.8f,
            "my newsletter" to 2.4f, "my website" to 1.6f, "my other video" to 1.8f,
            "i made a video" to 1.2f, "channel membership" to 2.2f, "join this channel" to 2.2f,
        ),
        AiCategories.INTERACTION to listOf(
            "like and subscribe" to 3.0f, "smash that like" to 3.0f,
            "hit the subscribe" to 2.8f, "subscribe button" to 2.2f,
            "notification bell" to 2.6f, "hit the bell" to 2.6f,
            "ring the bell" to 2.6f, "leave a comment" to 2.2f,
            "comment below" to 2.0f, "in the comments" to 0.9f,
            "let me know in the comments" to 2.2f, "share this video" to 2.0f,
            "don't forget to subscribe" to 2.8f, "if you haven't already subscribe" to 2.6f,
            "turn on notifications" to 2.4f,
        ),
        AiCategories.INTRO to listOf(
            "welcome back to" to 1.8f, "welcome to" to 1.0f, "hey guys" to 1.2f,
            "what's up guys" to 1.6f, "in today's video" to 2.0f,
            "in this video" to 1.0f, "today we're going to" to 1.8f,
            "today we are going to" to 1.8f, "let's get started" to 1.4f,
            "without further ado" to 1.8f, "yo what's up" to 1.6f,
        ),
        AiCategories.OUTRO to listOf(
            "thanks for watching" to 3.0f, "thank you for watching" to 3.0f,
            "see you in the next" to 2.8f, "see you next time" to 2.4f,
            "that's it for today" to 2.4f, "that is it for today" to 2.4f,
            "until next time" to 2.2f, "peace out" to 2.0f,
            "i'll see you" to 1.4f, "thanks so much for watching" to 3.0f,
        ),
        AiCategories.PREVIEW to listOf(
            "coming up" to 2.0f, "later in this video" to 1.8f,
            "stay tuned" to 2.0f, "but first" to 0.8f, "sneak peek" to 2.4f,
        ),
        AiCategories.MUSIC_OFFTOPIC to listOf(
            "let the music play" to 2.0f, "music playing" to 1.6f,
            "background music" to 1.4f,
        ),
    )

    /** Bias per category: spoken sponsor reads are rare, so the bar starts below zero. */
    private val bias: Map<String, Float> = mapOf(
        AiCategories.SPONSOR to -2.2f,
        AiCategories.SELFPROMO to -2.4f,
        AiCategories.INTERACTION to -2.4f,
        AiCategories.INTRO to -2.0f,
        AiCategories.OUTRO to -2.2f,
        AiCategories.PREVIEW to -2.6f,
        AiCategories.MUSIC_OFFTOPIC to -2.8f,
        AiCategories.FILLER to -1.0f,
    )

    private fun sigmoid(value: Float): Float = (1.0 / (1.0 + exp(-value.toDouble()))).toFloat()

    /**
     * Phrase-match score of [text] for [category] before the sigmoid: the sum
     * of matched lexicon weights. Exposed for tests and debugging.
     */
    fun rawScore(category: String, text: String): Float {
        val phrases = lexicon[category] ?: return bias[category] ?: 0f
        val normalized = " " + tokenize(text).joinToString(" ") + " "
        var score = bias[category] ?: 0f
        for ((phrase, weight) in phrases) {
            val needle = " " + phrase.lowercase().trim() + " "
            var from = 0
            while (true) {
                val at = normalized.indexOf(needle, from)
                if (at < 0) break
                score += weight
                from = at + needle.length
            }
        }
        return score
    }

    /** Probability that [text] belongs to [category], in [0, 1]. */
    fun probability(category: String, text: String): Float = sigmoid(rawScore(category, text))

    /** Probability per category for [text]; categories absent from the map score ~0. */
    fun classify(text: String): Map<String, Float> =
        AiCategories.ALL.associateWith { category -> probability(category, text) }
            .filterValues { it > 0.01f }
}
