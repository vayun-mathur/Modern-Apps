package com.vayunmathur.weather.platform

import android.content.Context
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.parseLocalIsoToEpochSec
import com.vayunmathur.weather.network.Minutely15

private data class PrecipSlot(
    val epoch: Long,
    val precip: Double,
)

/**
 * Short-range precipitation nowcast built from the bundle's 15-minute
 * [Minutely15] series. Returns a localized string like "Raining now",
 * "Rain in ~30 min", or "No rain in the next 2 hours" — or null when there
 * is no usable data.
 */
fun precipitationNowcast(
    context: Context,
    minutely15: Minutely15?,
    utcOffsetSeconds: Int,
    timeZone: kotlinx.datetime.TimeZone? = null,
    nowEpochSec: Long = System.currentTimeMillis() / MS_PER_SECOND,
): String? {
    val series = minutely15 ?: return null
    val slots = parsePrecipSlots(series, utcOffsetSeconds, timeZone)
    val horizon = nowEpochSec + HORIZON_SECONDS
    val hasCoverage = slots.any { it.epoch >= nowEpochSec - SLOT_SECONDS && it.epoch <= horizon }
    if (!hasCoverage) return null

    // Slot covering "now" (each slot spans 15 min).
    val currentSlot = slots.lastOrNull { it.epoch <= nowEpochSec }
    if (currentSlot != null && currentSlot.epoch >= nowEpochSec - SLOT_SECONDS && currentSlot.precip > 0.0) {
        return context.getString(R.string.precip_raining_now)
    }

    val next =
        slots.firstOrNull { it.epoch > nowEpochSec && it.epoch <= horizon && it.precip > 0.0 }
            ?: return context.getString(R.string.precip_no_rain_next_2h)
    return formatRainEta(context, next.epoch - nowEpochSec)
}

private fun parsePrecipSlots(
    series: Minutely15,
    utcOffsetSeconds: Int,
    timeZone: kotlinx.datetime.TimeZone?,
): List<PrecipSlot> {
    if (series.time.isEmpty() || series.precipitation.isEmpty()) return emptyList()
    val slots = ArrayList<PrecipSlot>(series.time.size)
    var prevEpoch: Long? = null
    for (i in series.time.indices) {
        // Zone-aware when the IANA zone resolves (the offset in force at
        // that local time); the fetch-time offset is the fallback.
        var epoch =
            (
                timeZone?.let { parseLocalIsoToEpochSec(series.time[i], it) }
                    ?: parseLocalIsoToEpochSec(series.time[i], utcOffsetSeconds)
            ) ?: continue
        // On DST fall-back, repeated local 15-min slots parse to the earlier
        // instant; push them forward strictly past the previous slot so the
        // second occurrence lands on its true post-transition epoch.
        prevEpoch?.let { prev -> while (epoch <= prev) epoch += SLOT_SECONDS }
        prevEpoch = epoch
        val precip = series.precipitation.getOrNull(i)?.takeIf { it.isFinite() } ?: 0.0
        slots.add(PrecipSlot(epoch, precip))
    }
    return slots
}

private fun formatRainEta(
    context: Context,
    deltaSec: Long,
): String {
    val mins = (deltaSec / SECONDS_PER_MINUTE).toInt()
    val rounded = ((mins + ROUNDING_HALF_STEP) / ROUNDING_STEP) * ROUNDING_STEP
    return if (rounded <= 0) {
        context.getString(R.string.precip_rain_starting_now)
    } else {
        context.getString(R.string.precip_rain_in_min, rounded)
    }
}

/** Length of one precipitation slot (15 minutes) in seconds. */
private const val SLOT_SECONDS = 15 * 60
private const val HORIZON_SECONDS = 2 * 3600L
private const val MS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60.0
private const val ROUNDING_STEP = 5
private const val ROUNDING_HALF_STEP = 2
