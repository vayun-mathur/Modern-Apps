package com.vayunmathur.library.wearlink.mediacontrols

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WearMediaControlsProtocolTest {
    @Test
    fun `state round trips and selects active`() {
        val state =
            MediaControlsState(
                sessions = listOf(MediaSessionSnapshot(id = "a", title = "Song", canPause = true)),
                activeSessionId = "a",
                listenerGranted = true,
                volume = 3,
                maxVolume = 15,
                generation = 7L,
            )
        val decoded =
            WearMediaControlsProtocol.json.decodeFromString<MediaControlsState>(
                WearMediaControlsProtocol.json.encodeToString(state),
            )
        assertEquals(state, decoded)
        assertEquals("Song", decoded.active?.title)
    }

    @Test
    fun `reduce selects session and clamps volume`() {
        val state =
            MediaControlsState(
                sessions = listOf(MediaSessionSnapshot(id = "a"), MediaSessionSnapshot(id = "b")),
                activeSessionId = "a",
                maxVolume = 10,
                volume = 9,
            )
        assertEquals(
            "b",
            reduceMediaState(state, MediaControlOp(MediaOpKind.SELECT_SESSION, sessionId = "b")).activeSessionId,
        )
        assertEquals(10, reduceMediaState(state, MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = 5)).volume)
        assertTrue(rotaryVolumeDelta(99) == 5)
    }
}
