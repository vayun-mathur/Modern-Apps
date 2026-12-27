package com.vayunmathur.games.kart.domain

import com.vayunmathur.games.kart.data.KartBuild
import com.vayunmathur.games.kart.data.YUU_DRIVER
import com.vayunmathur.games.kart.data.YUU_DRIVER_ID
import com.vayunmathur.sdk.controller.ControllerButton
import com.vayunmathur.sdk.controller.ControllerInput
import com.vayunmathur.sdk.controller.PlayerSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GamepadMapperTest {
    private fun pad(
        buttons: Long = 0L,
        axes: List<Float> = List(6) { 0f },
        hatX: Int = 0,
    ) = ControllerInput(playerId = "pad-7", seq = 1L, buttons = buttons, axes = axes, hatX = hatX)

    @Test
    fun recognizesHardwareControllerSourcesAndSlotClaimKeys() {
        assertTrue(GamepadMapper.isControllerSource(GamepadMapper.SOURCE_GAMEPAD))
        assertTrue(GamepadMapper.isControllerSource(GamepadMapper.SOURCE_JOYSTICK))
        assertTrue(GamepadMapper.isControllerSource(GamepadMapper.SOURCE_DPAD))
        assertFalse(GamepadMapper.isControllerSource(0))

        assertTrue(GamepadMapper.isSlotClaimKey(GamepadMapper.KEYCODE_BUTTON_A))
        assertTrue(GamepadMapper.isSlotClaimKey(GamepadMapper.KEYCODE_BUTTON_START))
        assertTrue(GamepadMapper.isSlotClaimKey(GamepadMapper.KEYCODE_DPAD_CENTER))
        assertFalse(GamepadMapper.isSlotClaimKey(999))
    }

    @Test
    fun mapsHardwareConsoleBindingsCleanly() {
        // A and R2 accelerate.
        assertEquals(1f, GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.A.bit)).throttle)
        assertEquals(1f, GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.RIGHT_TRIGGER.bit)).throttle)
        assertEquals(1f, GamepadMapper.mapHardwareInput(pad(axes = listOf(0f, 0f, 0f, 0f, 1f, 0f))).throttle)

        // B and L2 brake + drift.
        val b = GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.B.bit))
        assertEquals(1f, b.brake)
        assertTrue(b.drift)
        val l2 = GamepadMapper.mapHardwareInput(pad(axes = listOf(0f, 0f, 0f, 0f, 0f, 0.8f)))
        assertTrue(l2.brake > 0f && l2.drift)

        // X and L1 use item.
        assertTrue(GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.X.bit)).itemUse)
        assertTrue(GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.LEFT_SHOULDER.bit)).itemUse)

        // Y and R1 trigger rear-view look-back.
        assertTrue(GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.Y.bit)).lookBack)
        assertTrue(GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.RIGHT_SHOULDER.bit)).lookBack)

        // Start triggers pause; D-pad / left stick steer.
        assertTrue(GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.START.bit)).pause)
        assertTrue(GamepadMapper.mapHardwareInput(pad(buttons = ControllerButton.DPAD_LEFT.bit)).steering < 0f)
        assertTrue(GamepadMapper.mapHardwareInput(pad(axes = listOf(0.9f, 0f, 0f, 0f, 0f, 0f))).steering > 0f)
    }

    @Test
    fun mixedHardwareAndPhoneTvSlotAssignerSharesFourSlots() {
        val assigner = TvSlotAssigner()
        assertEquals(0, assigner.claimHardware(deviceId = 10, displayName = "Gamepad 1"))
        assertEquals(1, assigner.claimPhone(playerId = "phone-a", displayName = "Alex"))
        assertEquals(2, assigner.claimHardware(deviceId = 11, displayName = "Gamepad 2"))
        assertEquals(3, assigner.claimPhone(playerId = "phone-b", displayName = "Sam"))
        // 5th controller refused once 4 slots are full.
        assertNull(assigner.claimHardware(deviceId = 12, displayName = "Gamepad 3"))
        // Re-claiming an existing device returns its existing slot idempotently.
        assertEquals(0, assigner.claimHardware(deviceId = 10, displayName = "Gamepad 1"))
        // Releasing slot 1 frees it for the next controller.
        assertTrue(assigner.releasePhone("phone-a"))
        assertEquals(1, assigner.claimHardware(deviceId = 12, displayName = "Gamepad 3"))

        val tvSlots =
            GamepadMapper.buildTvSlots(
                listOf(
                    PlayerSlot("pad-10", "Gamepad 1", remote = false),
                    PlayerSlot("phone-a", "Alex", remote = true, avatarConfigJson = """{"hairStyle":2}"""),
                ),
            )
        assertEquals(4, tvSlots.size)
        assertEquals(TvSlotKind.CONTROLLER, tvSlots[0].kind)
        assertEquals(TvSlotKind.PHONE, tvSlots[1].kind)
        assertEquals(TvSlotKind.OPEN, tvSlots[2].kind)
        assertEquals(TvSlotKind.OPEN, tvSlots[3].kind)
    }

    @Test
    fun yuuDriverBuildUsesYuuSpecAndBalancedStats() {
        val build = KartBuild(driverId = YUU_DRIVER_ID)
        assertTrue(build.isYuu)
        assertEquals(YUU_DRIVER, build.driver)
        val stats = build.stats()
        assertTrue(stats.speed in 0.15f..1f && stats.handling in 0.15f..1f)
    }
}
