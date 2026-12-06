package com.vayunmathur.health.data

import android.content.Context
import com.vayunmathur.health.domain.WatchHeartRateSample
import com.vayunmathur.health.domain.WatchPassiveSummary
import java.io.File
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Watch-side rolling store for passive samples: a small JSON file holding the
 * recent heart-rate samples plus the latest daily step total. Bounded — only
 * the newest [MAX_SAMPLES] samples are kept; the phone summary is derived
 * from this, raw history is not archived on the watch.
 */
class WatchPassiveStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val json = Json { ignoreUnknownKeys = true }
    private var samples: List<WatchHeartRateSample> = load()
    var stepsDaily: Long = 0L
        private set

    @Synchronized
    fun addHeartRate(atMillis: Long, bpm: Double) {
        samples = (samples + WatchHeartRateSample(atMillis, bpm)).takeLast(MAX_SAMPLES)
        persist()
    }

    @Synchronized
    fun setStepsDaily(steps: Long) {
        stepsDaily = steps
        persist()
    }

    @Synchronized
    fun summary(generatedAtMillis: Long): WatchPassiveSummary =
        WatchPassiveSummary.aggregate(samples, stepsDaily, generatedAtMillis)

    private fun load(): List<WatchHeartRateSample> = runCatching {
        if (!file.exists()) emptyList()
        else json.decodeFromString(ListSerializer(WatchHeartRateSample.serializer()), file.readText())
    }.getOrDefault(emptyList())

    private fun persist() {
        runCatching { file.writeText(json.encodeToString(ListSerializer(WatchHeartRateSample.serializer()), samples)) }
    }

    companion object {
        const val FILE_NAME = "watch-passive.json"
        const val MAX_SAMPLES = 288 // ~a day of 5-minute passive samples
    }
}
