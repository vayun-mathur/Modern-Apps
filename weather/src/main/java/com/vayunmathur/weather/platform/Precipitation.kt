package com.vayunmathur.weather.platform

import android.content.Context
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.parseLocalIsoToEpochSec
import com.vayunmathur.weather.network.Minutely15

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
    nowEpochSec: Long = System.currentTimeMillis() / 1000,
): String? {
    val series = minutely15 ?: return null
    if (series.time.isEmpty() || series.precipitation.isEmpty()) return null

    val now = nowEpochSec
    val horizon = now + 2 * 3600

    data class Slot(val epoch: Long, val precip: Double)
    val slots = ArrayList<Slot>(series.time.size)
    var prevEpoch: Long? = null
    for (i in series.time.indices) {
        // Zone-aware when the IANA zone resolves (the offset in force at
        // that local time); the fetch-time offset is the fallback.
        var epoch = (timeZone?.let { parseLocalIsoToEpochSec(series.time[i], it) }
            ?: parseLocalIsoToEpochSec(series.time[i], utcOffsetSeconds)) ?: continue
        // On DST fall-back, repeated local 15-min slots parse to the earlier
        // instant; push them forward strictly past the previous slot so the
        // second occurrence lands on its true post-transition epoch.
        val prev = prevEpoch
        if (prev != null) {
            while (epoch <= prev) epoch += SLOT_SECONDS
        }
        prevEpoch = epoch
        val precip = series.precipitation.getOrNull(i)?.takeIf { it.isFinite() } ?: 0.0
        slots.add(Slot(epoch, precip))
    }
    if (slots.isEmpty()) return null
    // Stale or future-only series with no slot covering now..horizon has no usable data.
    val hasCoverage = slots.any { it.epoch >= now - SLOT_SECONDS && it.epoch <= horizon }
    if (!hasCoverage) return null
    // Slot covering "now" (each slot spans 15 min).
    val currentSlot = slots.lastOrNull { it.epoch <= now }
    if (currentSlot != null && currentSlot.epoch >= now - SLOT_SECONDS && currentSlot.precip > 0.0) {
        return context.getString(R.string.precip_raining_now)
    }

    val next = slots.firstOrNull { it.epoch > now && it.epoch <= horizon && it.precip > 0.0 }
        ?: return context.getString(R.string.precip_no_rain_next_2h)

    val mins = ((next.epoch - now) / 60.0).toInt()
    val rounded = ((mins + 2) / 5) * 5 // nearest 5 min
    return if (rounded <= 0) {
        context.getString(R.string.precip_rain_starting_now)
    } else {
        context.getString(R.string.precip_rain_in_min, rounded)
    }
}

/** Length of one precipitation slot (15 minutes) in seconds. */
private const val SLOT_SECONDS = 15 * 60
