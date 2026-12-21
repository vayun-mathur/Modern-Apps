package com.vayunmathur.calendar.ui

import com.vayunmathur.calendar.data.Instance
import kotlinx.datetime.LocalDate

/**
 * One visible horizontal slice of an event inside a row of consecutive days.
 *
 * [startCol] and [endCol] are inclusive indices into the row's day list.
 * [continuesFromPrevious] and [continuesToNext] mark whether the event extends
 * beyond the row's first or last day so the bar can bleed to the page edge with
 * flat square corners on the continued side.
 */
data class SpanSegment(
    val instance: Instance,
    val startCol: Int,
    val endCol: Int,
    val lane: Int,
    val continuesFromPrevious: Boolean,
    val continuesToNext: Boolean,
)

/**
 * Packed horizontal segments for a single row of days together with the total
 * lane count and the per-column count of vertical lanes reserved above any
 * column-local single-day timed events.
 */
data class SpanLayout(
    val segments: List<SpanSegment>,
    val laneCount: Int,
    val columnTopLanes: List<Int>,
)

private data class SpanCandidate(
    val instance: Instance,
    val startCol: Int,
    val endCol: Int,
    val continuesFromPrevious: Boolean,
    val continuesToNext: Boolean,
    val eventFirst: LocalDate,
    val totalSpanDays: Int,
)

private val EPOCH_DATE = LocalDate.fromEpochDays(0)

/**
 * Returns whether [instance] renders in the horizontal spanning band of a month
 * or summary grid: every multi-day event (all-day or timed) plus every all-day
 * event so single-day all-day chips pack cleanly alongside multi-day bars.
 */
internal fun Instance.usesSpanningBand(): Boolean = allDay || spanDays.size > 1

/**
 * Clips [instances] to [days] (assumed strictly ascending) and greedily packs
 * them into non-overlapping horizontal lanes.
 *
 * Ordering keeps continuations from the previous row pinned at the top in their
 * original start-date order, then sorts left-to-right with longer spans before
 * shorter ones and all-day events before timed ones.
 *
 * When [spanningBandOnly] is true, single-day timed events are excluded so they
 * remain in per-day columns below the spanning band.
 */
fun computeSpanSegments(
    instances: List<Instance>,
    days: List<LocalDate>,
    spanningBandOnly: Boolean = false,
): SpanLayout {
    if (days.isEmpty() || instances.isEmpty()) {
        return SpanLayout(emptyList(), 0, List(days.size) { 0 })
    }

    val rowFirst = days.first()
    val rowLast = days.last()
    val unique = instances.distinctBy { Triple(it.id, it.eventID, it.begin) }

    val candidates =
        buildList {
            for (instance in unique) {
                val span = instance.spanDays
                if (span.isEmpty()) continue
                if (spanningBandOnly && !instance.usesSpanningBand()) continue
                val eventFirst = span.first()
                val eventLast = span.last()
                if (eventLast < rowFirst || eventFirst > rowLast) continue
                val startCol = days.indexOfFirst { it >= eventFirst }
                val endCol = days.indexOfLast { it <= eventLast }
                if (startCol < 0 || endCol < startCol) continue
                add(
                    SpanCandidate(
                        instance = instance,
                        startCol = startCol,
                        endCol = endCol,
                        continuesFromPrevious = eventFirst < rowFirst,
                        continuesToNext = eventLast > rowLast,
                        eventFirst = eventFirst,
                        totalSpanDays = span.size,
                    ),
                )
            }
        }

    if (candidates.isEmpty()) {
        return SpanLayout(emptyList(), 0, List(days.size) { 0 })
    }

    val sorted =
        candidates.sortedWith(
            compareBy<SpanCandidate>(
                { it.startCol },
                { if (it.continuesFromPrevious) 0 else 1 },
                { if (it.continuesFromPrevious) it.eventFirst else EPOCH_DATE },
                { -(it.endCol - it.startCol) },
                { -it.totalSpanDays },
                { if (it.instance.allDay) 0 else 1 },
                { it.instance.startDateTime },
                { it.instance.id },
            ),
        )

    val laneEnds = mutableListOf<Int>()
    val colLanes = IntArray(days.size)
    val segments = ArrayList<SpanSegment>(sorted.size)

    for (candidate in sorted) {
        var lane = laneEnds.indexOfFirst { it < candidate.startCol }
        if (lane < 0) {
            lane = laneEnds.size
            laneEnds.add(candidate.endCol)
        } else {
            laneEnds[lane] = candidate.endCol
        }
        segments.add(
            SpanSegment(
                instance = candidate.instance,
                startCol = candidate.startCol,
                endCol = candidate.endCol,
                lane = lane,
                continuesFromPrevious = candidate.continuesFromPrevious,
                continuesToNext = candidate.continuesToNext,
            ),
        )
        val required = lane + 1
        for (col in candidate.startCol..candidate.endCol) {
            if (colLanes[col] < required) colLanes[col] = required
        }
    }

    return SpanLayout(
        segments = segments,
        laneCount = laneEnds.size,
        columnTopLanes = colLanes.toList(),
    )
}
