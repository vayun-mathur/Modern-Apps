package com.vayunmathur.taxi.ui

import com.vayunmathur.taxi.R
import com.vayunmathur.taxi.data.RideStatus
import com.vayunmathur.taxi.notifications.RideLiveUpdate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: terminal is a polling-stop condition, not a completion claim.
 * A ride the server reports as `lapsed` (request expired, no driver was ever
 * assigned) or `canceled` ended without a trip, so neither the tracking
 * header nor the Live Update notification may call it "Ride complete".
 * Rides that actually reached the destination keep the completion label.
 */
class TerminalRideLabelTest {

    @Test
    fun lapsedRideIsEndedNotCompleteOnTrackingHeader() {
        assertEquals(R.string.ride_ended, statusLabel(RideStatus.LAPSED, ended = false))
        assertEquals(R.string.ride_ended, statusLabel(RideStatus.LAPSED, ended = true))
    }

    @Test
    fun canceledRideIsEndedNotCompleteOnTrackingHeader() {
        assertEquals(R.string.ride_ended, statusLabel(RideStatus.CANCELED, ended = false))
    }

    @Test
    fun finishedRidesKeepCompleteOnTrackingHeader() {
        assertEquals(R.string.ride_complete, statusLabel(RideStatus.DROPPED_OFF, ended = false))
        assertEquals(R.string.ride_complete, statusLabel(RideStatus.COMPLETED, ended = false))
        assertEquals(R.string.ride_complete, statusLabel(RideStatus.PROCESSED, ended = false))
    }

    @Test
    fun lapsedAndCanceledRidesAreEndedNotCompleteInLiveUpdate() {
        // Milestone index 4 is the terminal (COMPLETE) progress milestone.
        assertEquals(R.string.ride_ended, RideLiveUpdate.statusLabelRes(RideStatus.LAPSED, 4))
        assertEquals(R.string.ride_ended, RideLiveUpdate.statusLabelRes(RideStatus.CANCELED, 4))
    }

    @Test
    fun finishedRidesKeepCompleteInLiveUpdate() {
        assertEquals(R.string.ride_complete, RideLiveUpdate.statusLabelRes(RideStatus.COMPLETED, 4))
        assertEquals(R.string.ride_complete, RideLiveUpdate.statusLabelRes(RideStatus.DROPPED_OFF, 4))
        assertEquals(R.string.ride_complete, RideLiveUpdate.statusLabelRes(RideStatus.PROCESSED, 4))
    }

    @Test
    fun liveRideLabelsAreUnchangedInLiveUpdate() {
        assertEquals(
            R.string.status_finding_driver,
            RideLiveUpdate.statusLabelRes(RideStatus.PENDING, 0),
        )
        assertEquals(
            R.string.status_on_trip,
            RideLiveUpdate.statusLabelRes(RideStatus.PICKED_UP, 3),
        )
    }
}
