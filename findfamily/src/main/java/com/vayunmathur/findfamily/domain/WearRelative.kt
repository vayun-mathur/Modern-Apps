package com.vayunmathur.findfamily.domain

import com.vayunmathur.library.wearlink.findfamily.WearMotion
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.wearBearingDegrees
import com.vayunmathur.library.wearlink.findfamily.wearCompass
import com.vayunmathur.library.wearlink.findfamily.wearDistanceMeters
import com.vayunmathur.library.wearlink.findfamily.wearIsStale
import kotlin.math.sqrt

/** Human distance summary: metres under 1 km, one-decimal km beyond. */
fun wearFormatDistance(meters: Double): String = when {
    !meters.isFinite() || meters < 0 -> ""
    meters < 1_000 -> "${meters.toInt()} m"
    else -> "${((meters / 100.0).toInt() / 10.0)} km"
}

/** Short age for a timestamp: "just now", "5m ago", "2h ago", "3d ago"; "" when unknown. */
fun wearAgeLabel(atMillis: Long, nowMillis: Long): String {
    if (atMillis <= 0L) return ""
    val age = (nowMillis - atMillis).coerceAtLeast(0L)
    return when {
        age < 60_000L -> "just now"
        age < 3_600_000L -> "${age / 60_000L}m ago"
        age < 86_400_000L -> "${age / 3_600_000L}h ago"
        else -> "${age / 86_400_000L}d ago"
    }
}

/** Stale label for a person, e.g. "Stale · 2h ago"; empty when fresh. */
fun wearStaleLabel(person: WearPerson, nowMillis: Long): String =
    if (wearIsStale(person, nowMillis)) {
        val age = wearAgeLabel(person.updatedAtMillis, nowMillis)
        if (age.isEmpty()) "No location yet" else "Stale · $age"
    } else {
        ""
    }

/** Distance + compass summary from self to [person]; "" when either end lacks a fix. */
fun wearDistanceSummary(self: WearPerson?, person: WearPerson): String {
    val selfLat = self?.latE7 ?: return ""
    val selfLon = self.lonE7 ?: return ""
    val personLat = person.latE7 ?: return ""
    val personLon = person.lonE7 ?: return ""
    if (person.isSelf) return ""
    val dist = wearDistanceMeters(selfLat, selfLon, personLat, personLon)
    val bearing = wearBearingDegrees(selfLat, selfLon, personLat, personLon)
    return "${wearFormatDistance(dist)} ${wearCompass(bearing)}"
}

/**
 * Compact secondary line for a person chip on the watch home list, without
 * duplicating "No location yet" or repeating the fix age beside a stale label.
 */
fun wearPersonSecondarySummary(
    self: WearPerson?,
    person: WearPerson,
    nowMillis: Long,
    noLocationText: String = "No location yet",
): String {
    val hasFix = person.latE7 != null && person.lonE7 != null
    val staleRaw = wearStaleLabel(person, nowMillis)
    val stale = if (staleRaw.isNotEmpty() && person.updatedAtMillis <= 0L) noLocationText else staleRaw
    val place = when {
        person.placeLabel.isNotBlank() -> person.placeLabel
        !hasFix && stale.isEmpty() -> noLocationText
        else -> ""
    }
    val distance = wearDistanceSummary(self, person)
    val age = if (stale.isEmpty()) wearAgeLabel(person.updatedAtMillis, nowMillis) else ""
    val battery = if (person.batteryPercent >= 0) "${person.batteryPercent}%" else ""
    val motion = when (person.motion) {
        WearMotion.MOVING -> "Moving"
        WearMotion.STATIONARY -> "Still"
        WearMotion.UNKNOWN -> ""
    }
    return listOf(place, distance, age, stale, battery, motion)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
}

/**
 * Detail lines for a person on the watch person screen, without duplicating
 * "No location yet" or repeating the age on both "Updated …" and "Stale · …".
 */
fun wearPersonDetailLines(
    person: WearPerson,
    self: WearPerson?,
    nowMillis: Long,
    noLocationText: String = "No location yet",
): List<String> = buildList {
    val hasFix = person.latE7 != null && person.lonE7 != null
    val staleRaw = wearStaleLabel(person, nowMillis)
    val stale = if (staleRaw.isNotEmpty() && person.updatedAtMillis <= 0L) noLocationText else staleRaw
    when {
        person.placeLabel.isNotBlank() -> add(person.placeLabel)
        !hasFix && stale.isEmpty() -> add(noLocationText)
    }
    wearDistanceSummary(self, person).takeIf { it.isNotBlank() }?.let { add(it) }
    if (stale.isNotBlank()) {
        add(stale)
    } else {
        val age = wearAgeLabel(person.updatedAtMillis, nowMillis)
        if (age.isNotBlank()) add("Updated $age")
    }
    if (person.accuracyMeters >= 0) add("Accuracy ±${person.accuracyMeters} m")
    if (person.source == "NETWORK_SIGHTING") add("Seen nearby by another phone — approximate")
    if (person.source == "SHUTDOWN") add("Last fix before that phone switched off")
    if (person.source == "BATTERY_LOW") add("Last fix before that phone ran low")
    if (person.batteryPercent >= 0) add("Battery ${person.batteryPercent}%")
    add(
        when (person.motion) {
            WearMotion.MOVING -> "Moving"
            WearMotion.STATIONARY -> "Stationary"
            WearMotion.UNKNOWN -> "Motion unknown"
        },
    )
    if (person.placeSinceMillis > 0L && person.placeLabel.isNotBlank()) {
        val since = wearAgeLabel(person.placeSinceMillis, nowMillis)
        if (since.isNotBlank()) add("At this place since $since")
    }
}

/**
 * North-up relative projection for the watch Canvas: centre at the
 * region centre, radius fits half the smaller viewport side minus [insetPx]
 * so rim markers are never clipped. Pure so the relative-view math is
 * unit-testable without a Canvas.
 */
data class WearRelativeProjection(
    val viewportWidthPx: Float,
    val viewportHeightPx: Float,
    val radiusM: Int,
    val insetPx: Float = 0f,
) {
    val plotRadiusPx: Float
        get() = (minOf(viewportWidthPx, viewportHeightPx) / 2f - insetPx).coerceAtLeast(1f)

    val pixelsPerMeter: Double
        get() = plotRadiusPx.toDouble() / radiusM.coerceAtLeast(1)

    /** Screen (x, y) for metres east/north of the centre. North is up. */
    fun project(eastM: Double, northM: Double): Pair<Float, Float> {
        val x = viewportWidthPx / 2.0 + eastM * pixelsPerMeter
        val y = viewportHeightPx / 2.0 - northM * pixelsPerMeter
        return x.toFloat() to y.toFloat()
    }

    /** True when metres (e/n) fall inside the region radius. */
    fun inside(eastM: Double, northM: Double): Boolean =
        sqrt(eastM * eastM + northM * northM) <= radiusM
}
