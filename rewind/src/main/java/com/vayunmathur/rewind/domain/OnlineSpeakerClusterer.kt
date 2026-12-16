package com.vayunmathur.rewind.domain

import kotlin.math.sqrt

/**
 * Online speaker clustering for one conversation: each utterance embedding is compared
 * (cosine) against running centroids. At/above [threshold] it joins that speaker and the
 * centroid moves (running average); below, it starts Speaker N+1. Pure and deterministic,
 * so Phase 0 benches and unit tests need no native model. No overlap detection by design.
 */
class OnlineSpeakerClusterer(private val threshold: Double = 0.70) {
    private val centroids = mutableListOf<FloatArray>()
    private val counts = mutableListOf<Int>()

    val speakerCount: Int get() = centroids.size

    fun assign(embedding: FloatArray): String {
        if (embedding.isEmpty()) return "Speaker 1"
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (index in centroids.indices) {
            val score = cosine(embedding, centroids[index])
            if (score > bestScore) { bestScore = score; best = index }
        }
        if (best >= 0 && bestScore >= threshold) {
            val centroid = centroids[best]
            val count = counts[best]
            for (i in centroid.indices) centroid[i] = (centroid[i] * count + embedding[i]) / (count + 1)
            counts[best] = count + 1
            return "Speaker ${best + 1}"
        }
        centroids += embedding.copyOf()
        counts += 1
        return "Speaker ${centroids.size}"
    }

    fun reset() { centroids.clear(); counts.clear() }

    companion object {
        fun cosine(a: FloatArray, b: FloatArray): Double {
            var dot = 0.0; var normA = 0.0; var normB = 0.0
            val n = minOf(a.size, b.size)
            for (i in 0 until n) { dot += a[i] * b[i]; normA += a[i] * a[i]; normB += b[i] * b[i] }
            val denom = sqrt(normA) * sqrt(normB)
            return if (denom == 0.0) 0.0 else dot / denom
        }
    }
}
