package com.vayunmathur.home.domain

import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.LevelAttribute
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffAttribute
import com.vayunmathur.home.protocol.OnOffCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pure hub reducer rules. Fixtures are fixed constants. */
class HubReducerTest {
    private val tvState =
        HubState(
            rooms = listOf(HubRoom("living-room", "Living room")),
            devices =
                listOf(
                    HubDeviceState(
                        nodeId = 1L,
                        name = "This TV",
                        roomId = "living-room",
                        backend = DeviceBackend.TV_SELF,
                        endpoints = mapOf(1 to listOf(ClusterId.ON_OFF, ClusterId.LEVEL_CONTROL)),
                    ),
                ),
            attributes =
                listOf(
                    HubAttributeState(1L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF, "true"),
                    HubAttributeState(1L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL, "100"),
                ),
        )

    @Test
    fun toggleFlipsOnOff() {
        val result = HubReducer.applyCommand(tvState, 1L, 1, ClusterId.ON_OFF, OnOffCommand.TOGGLE, emptyMap())
        assertTrue(result.applied)
        assertEquals("false", result.state.attribute(1L, 1, ClusterId.ON_OFF, OnOffAttribute.ON_OFF))
    }

    @Test
    fun moveToLevelClampsIntoState() {
        val result =
            HubReducer.applyCommand(
                tvState,
                1L,
                1,
                ClusterId.LEVEL_CONTROL,
                LevelCommand.MOVE_TO_LEVEL,
                mapOf(LevelCommand.ARG_LEVEL to "254"),
            )
        assertTrue(result.applied)
        assertEquals("254", result.state.attribute(1L, 1, ClusterId.LEVEL_CONTROL, LevelAttribute.CURRENT_LEVEL))
    }

    @Test
    fun unknownDeviceIsRefused() {
        val result = HubReducer.applyCommand(tvState, 99L, 1, ClusterId.ON_OFF, OnOffCommand.ON, emptyMap())
        assertFalse(result.applied)
    }

    @Test
    fun levelScaleConvertsBothWays() {
        assertEquals(127, LevelScale.matterToStream(127, 255))
        assertEquals(254, LevelScale.streamToMatter(255, 255))
        assertEquals(0, LevelScale.streamToMatter(0, 0))
    }
}
