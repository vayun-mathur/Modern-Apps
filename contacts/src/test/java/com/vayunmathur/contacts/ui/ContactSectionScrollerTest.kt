package com.vayunmathur.contacts.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * FAB-excluded scale of the contact list section scroller. The numbers model a phone
 * track: 2000px tall, 100px top content inset, 48dp-class pill (140px at this density),
 * 88dp-class FAB clearance (260px) above a 140px bottom window inset (3-button nav).
 */
class ContactSectionScrollerTest {
    private val trackHeight = 2000
    private val topInset = 100
    private val thumbHeight = 140
    private val windowInset = 140
    private val clearance = 260

    private val fabZone = fabZoneHeightPx(windowInset, clearance) // 400
    private val bottomLimit = scrollerBottomLimitPx(trackHeight, 0, fabZone) // 1600
    private val travel = scrollerTravelPx(bottomLimit, topInset, thumbHeight) // 1360

    @Test
    fun fabZoneStacksWindowInsetAndClearance() {
        assertEquals(400, fabZoneHeightPx(windowInset, clearance))
        assertEquals(clearance, fabZoneHeightPx(0, clearance))
        assertEquals(0, fabZoneHeightPx(0, 0))
        assertEquals(0, fabZoneHeightPx(-10, -5))
    }

    @Test
    fun bottomLimitHonoursHigherOfListInsetAndFabZone() {
        // FAB zone higher than the list's own bottom content inset: FAB wins.
        assertEquals(1600, scrollerBottomLimitPx(trackHeight, 0, fabZone))
        assertEquals(1600, scrollerBottomLimitPx(trackHeight, 200, fabZone))
        // A taller bottom inset (e.g. a bottom bar) wins over the FAB zone.
        assertEquals(trackHeight - 500, scrollerBottomLimitPx(trackHeight, 500, fabZone))
        // Degenerate track never goes negative.
        assertEquals(0, scrollerBottomLimitPx(300, 0, fabZone))
    }

    @Test
    fun thumbAtExtremesStaysOutOfFabZone() {
        // Top of the scale: pill top on the top content inset.
        assertEquals(topInset, scrollerThumbOffsetPx(0f, topInset, travel))
        // End of the scale: pill bottom exactly on the FAB-excluded bottom limit,
        // i.e. a full FAB zone away from the track bottom.
        val endOffset = scrollerThumbOffsetPx(1f, topInset, travel)
        assertEquals(bottomLimit - thumbHeight, endOffset)
        assertEquals(fabZone, trackHeight - (endOffset + thumbHeight))
        // And the plain list-end limit without any FAB (zone smaller than inset) is kept.
        val noFabLimit = scrollerBottomLimitPx(trackHeight, 0, 0)
        assertEquals(
            noFabLimit - thumbHeight,
            scrollerThumbOffsetPx(1f, topInset, scrollerTravelPx(noFabLimit, topInset, thumbHeight)),
        )
    }

    @Test
    fun thumbMappingIsLinearAndClamped() {
        assertEquals(topInset + travel / 2, scrollerThumbOffsetPx(0.5f, topInset, travel))
        assertTrue(scrollerThumbOffsetPx(0.25f, topInset, travel) < scrollerThumbOffsetPx(0.75f, topInset, travel))
        // Out-of-range progress clamps to the same extremes instead of leaving the track.
        assertEquals(scrollerThumbOffsetPx(0f, topInset, travel), scrollerThumbOffsetPx(-1f, topInset, travel))
        assertEquals(scrollerThumbOffsetPx(1f, topInset, travel), scrollerThumbOffsetPx(2f, topInset, travel))
    }

    @Test
    fun fullTravelDragReachesTrueListEnd() {
        // One full-travel drag moves progress 0 -> 1 exactly; half travel lands mid-scale
        // on the same offset the pill shows there, so finger and pill never disagree.
        assertTrue(travel > 0)
        val draggedProgress = (0f + travel / travel.toFloat()).coerceIn(0f, 1f)
        assertEquals(1f, draggedProgress)
        assertEquals(
            scrollerThumbOffsetPx(0.5f, topInset, travel),
            topInset + (draggedProgress / 2 * travel).toInt(),
        )
        assertEquals(travel, scrollerThumbOffsetPx(1f, topInset, travel) - scrollerThumbOffsetPx(0f, topInset, travel))
    }

    @Test
    fun degenerateTrackHasNoTravel() {
        // Track shorter than insets + pill: no travel, pill pinned at the top inset.
        val tinyLimit = scrollerBottomLimitPx(300, 0, fabZoneHeightPx(0, clearance))
        assertEquals(0, scrollerTravelPx(tinyLimit, topInset, thumbHeight))
        assertEquals(topInset, scrollerThumbOffsetPx(1f, topInset, 0))
        assertEquals(0, scrollerTravelPx(0, 0, 0))
    }

    @Test
    fun progressForYMapsTrackEndpointsCleanly() {
        val topCenter = topInset + thumbHeight / 2f
        val bottomCenter = bottomLimit - thumbHeight / 2f
        assertEquals(0f, scrollerProgressForY(topCenter, topInset, thumbHeight, travel), 0.001f)
        assertEquals(1f, scrollerProgressForY(bottomCenter, topInset, thumbHeight, travel), 0.001f)
        assertEquals(0.5f, scrollerProgressForY((topCenter + bottomCenter) / 2f, topInset, thumbHeight, travel), 0.001f)
        // Above top and into/below the FAB zone clamp to [0, 1].
        assertEquals(0f, scrollerProgressForY(0f, topInset, thumbHeight, travel), 0.001f)
        assertEquals(1f, scrollerProgressForY(trackHeight.toFloat(), topInset, thumbHeight, travel), 0.001f)
        assertEquals(0f, scrollerProgressForY(500f, topInset, thumbHeight, 0), 0.001f)
    }
}
