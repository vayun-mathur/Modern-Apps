package com.vayunmathur.health.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One passive heart-rate sample from the watch (bpm at an epoch-millis instant). */
@Serializable
data class WatchHeartRateSample(val atMillis: Long, val bpm: Double)

/**
 * Rolling passive-sensing summary produced on the watch and published to the
 * phone over the Watch conduit. Summary only by design: no raw waveforms, no
 * per-second series — the phone is the archive and this is its input.
 */
@Serializable
data class WatchPassiveSummary(
    val generatedAtMillis: Long = 0L,
    val heartRateSamples: Int = 0,
    val heartRateAvgBpm: Double = 0.0,
    val heartRateMinBpm: Double = 0.0,
    val heartRateMaxBpm: Double = 0.0,
    val latestHeartRateBpm: Double = 0.0,
    val stepsDaily: Long = 0L,
) {
    companion object {
        val json: Json = Json { ignoreUnknownKeys = true }

        /** Fold [samples] (any order) and the latest daily step total into a summary. */
        fun aggregate(samples: List<WatchHeartRateSample>, stepsDaily: Long, generatedAtMillis: Long): WatchPassiveSummary {
            if (samples.isEmpty()) return WatchPassiveSummary(generatedAtMillis = generatedAtMillis, stepsDaily = stepsDaily)
            val sorted = samples.sortedBy { it.atMillis }
            return WatchPassiveSummary(
                generatedAtMillis = generatedAtMillis,
                heartRateSamples = sorted.size,
                heartRateAvgBpm = sorted.sumOf { it.bpm } / sorted.size,
                heartRateMinBpm = sorted.minOf { it.bpm },
                heartRateMaxBpm = sorted.maxOf { it.bpm },
                latestHeartRateBpm = sorted.last().bpm,
                stepsDaily = stepsDaily,
            )
        }
    }

    fun encode(): String = json.encodeToString(serializer(), this)
}
