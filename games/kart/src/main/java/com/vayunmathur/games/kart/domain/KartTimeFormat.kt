package com.vayunmathur.games.kart.domain

import java.util.Locale

/** Pure lap and race-clock formatting helpers shared by the race HUD. */
object KartTimeFormat {
    /** Format a completed lap time as `m:ss.mmm`, e.g. `0:24.318`. */
    fun formatLapTime(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val minutes = total / 60_000
        val seconds = (total % 60_000) / 1_000
        val millis = total % 1_000
        return "$minutes:%02d.%03d".format(Locale.US, seconds, millis)
    }

    /** Format live elapsed race time as `m:ss.d`, e.g. `0:42.5`. */
    fun formatRaceTimer(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val minutes = total / 60_000
        val seconds = (total % 60_000) / 1_000
        val tenths = (total % 1_000) / 100
        return "$minutes:%02d.%d".format(Locale.US, seconds, tenths)
    }
}
