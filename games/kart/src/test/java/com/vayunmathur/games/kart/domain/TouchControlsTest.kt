package com.vayunmathur.games.kart.domain

import com.vayunmathur.sdk.controller.ControllerButton
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TouchControlsTest {
    @Test fun releasedIsNeutral() {
        assertEquals(KartControl.NEUTRAL, TouchDriveState.RELEASED.toKartControl())
    }

    @Test fun gasIsFullThrottle() {
        val control = TouchDriveState(gas = true).toKartControl()
        assertEquals(1f, control.throttle)
        assertEquals(0f, control.brake)
    }

    @Test fun steeringDirectionsAndCancel() {
        assertEquals(-1f, TouchDriveState(steerLeft = true).toKartControl().steering)
        assertEquals(1f, TouchDriveState(steerRight = true).toKartControl().steering)
        // Both thumbs down at once is a panic, not a direction.
        assertEquals(0f, TouchDriveState(steerLeft = true, steerRight = true).toKartControl().steering)
    }

    @Test fun encodesOntoControllerInputTheRaceLoopReads() {
        // The race loop only ever sees ControllerInput, so the touch state must
        // survive the encode -> GameInputLoop.normalize round trip unchanged.
        val state = TouchDriveState(steerLeft = true, gas = true, drift = true, item = true)
        val input = state.toControllerInput("p1", seq = 7L)
        assertEquals("p1", input.playerId)
        assertEquals(7L, input.seq)
        assertTrue(input.isPressed(ControllerButton.A))
        assertTrue(input.isPressed(ControllerButton.RIGHT_SHOULDER))
        val control = GameInputLoop.normalize(input)
        assertEquals(1f, control.throttle)
        assertEquals(-1f, control.steering)
        assertEquals(0f, control.brake)
        assertTrue(control.drift)
        assertTrue(control.itemUse)
    }

    @Test fun brakeEncodesOnTheBrakeAxis() {
        val control =
            GameInputLoop.normalize(
                TouchDriveState(brake = true).toControllerInput("p1"),
            )
        assertEquals(1f, control.brake)
        assertEquals(0f, control.throttle)
    }

    @Test fun touchKartActuallyMovesInPlaceholderRace() {
        // End-to-end at the domain layer: held gas through the encode the
        // ViewModel uses, fed the way the tick loop feeds it, moves the kart.
        val race = PlaceholderRace(playerIds = listOf("p1"), aiCount = 0)
        val input = TouchDriveState(gas = true).toControllerInput("p1")
        race.setControl("p1", GameInputLoop.normalize(input))
        race.tick(1f)
        assertTrue(race.lapProgress("p1") > 0f)
    }
}
