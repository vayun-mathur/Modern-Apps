package com.vayunmathur.library.wearlink.watchfaces

import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearWatchFacesProtocolTest {
    private val own =
        WatchFaceItem(
            component = "com.vayunmathur.watch/com.vayunmathur.watch.wear.service.AnalogWatchFaceService",
            packageName = "com.vayunmathur.watch",
            className = "com.vayunmathur.watch.wear.service.AnalogWatchFaceService",
            label = "Watch Analog",
            isOwn = true,
        )
    private val other =
        WatchFaceItem(
            component = "com.example.faces/com.example.faces.FaceService",
            packageName = "com.example.faces",
            className = "com.example.faces.FaceService",
            label = "Other",
        )

    @Test
    fun `state round trips and resolves selected`() {
        val state = WatchFacesState(faces = listOf(own, other), selectedComponent = own.component, generation = 3L)
        val decoded =
            WearWatchFacesProtocol.json.decodeFromString<WatchFacesState>(
                WearWatchFacesProtocol.json.encodeToString(state),
            )
        assertEquals(state, decoded)
        assertEquals(own, decoded.selected)
        assertEquals("AnalogWatchFaceService", own.simpleClassName)
    }

    @Test
    fun `hint matching prefers component then package then class and never guesses`() {
        val faces = listOf(own, other)
        assertEquals(own, selectWatchFaceComponent(faces, own.component))
        assertEquals(other, selectWatchFaceComponent(faces, "com.example.faces"))
        assertEquals(own, selectWatchFaceComponent(faces, "AnalogWatchFaceService"))
        assertNull(selectWatchFaceComponent(faces, null))
        assertNull(selectWatchFaceComponent(faces, ""))
        assertNull(selectWatchFaceComponent(faces, "com.missing.Face"))
    }

    @Test
    fun `picker candidates are specific first and chooser last`() {
        val candidates = pickerCandidates(own.component)
        assertEquals(WearWatchFacesProtocol.ACTION_CHANGE_LIVE_WALLPAPER, candidates.first().action)
        assertEquals(own.component, candidates.first().componentExtra)
        // First candidate is addressed explicitly to the stock sysui
        // all-faces picker; an implicit CHANGE_LIVE_WALLPAPER (which
        // resolves to a per-face editor) is never offered.
        assertEquals(WearWatchFacesProtocol.SYSTEM_PICKER_COMPONENT, candidates.first().explicitComponent)
        assertEquals(
            "com.google.android.wearable.sysui/" +
                "com.google.android.clockwork.sysui.mainui.module.watchfacepicker2.WatchFacePickerAllFacesActivity",
            WearWatchFacesProtocol.SYSTEM_PICKER_COMPONENT,
        )
        assertTrue(
            candidates.none {
                it.action == WearWatchFacesProtocol.ACTION_CHANGE_LIVE_WALLPAPER && it.explicitComponent == null
            },
        )
        assertEquals(WearWatchFacesProtocol.ACTION_LIVE_WALLPAPER_CHOOSER, candidates.last().action)
        assertNull(candidates.last().componentExtra)
        assertNull(candidates.last().explicitComponent)
        // Plain picker request: no component extra is fabricated, but
        // the explicit sysui picker is still the first candidate.
        val plain = pickerCandidates("")
        assertEquals(2, plain.size)
        assertEquals(WearWatchFacesProtocol.SYSTEM_PICKER_COMPONENT, plain.first().explicitComponent)
        assertNull(plain.first().componentExtra)
    }

    @Test
    fun `only known faces may be selected`() {
        val state = WatchFacesState(faces = listOf(own))
        assertTrue(isKnownFaceOp(state, WatchFaceOp(WatchFaceOpKind.SELECT_FACE, own.component)))
        assertTrue(isKnownFaceOp(state, WatchFaceOp(WatchFaceOpKind.OPEN_PICKER)))
        assertFalse(isKnownFaceOp(state, WatchFaceOp(WatchFaceOpKind.SELECT_FACE, other.component)))
        assertFalse(isKnownFaceOp(state, WatchFaceOp(WatchFaceOpKind.SELECT_FACE, "")))
    }

    @Test
    fun `appId is the route key of both exact paths`() {
        assertEquals("watchfaces", WearWatchFacesProtocol.APP_ID)
        assertEquals("/watchfaces/state", WearWatchFacesProtocol.STATE_PATH)
        assertEquals("/watchfaces/op", WearWatchFacesProtocol.OP_PATH)
        assertEquals("watchfaces", ConduitProtocol.routeKey(WearWatchFacesProtocol.STATE_PATH))
        assertEquals("watchfaces", ConduitProtocol.routeKey(WearWatchFacesProtocol.OP_PATH))
        assertTrue(ConduitProtocol.owns(WearWatchFacesProtocol.APP_ID, WearWatchFacesProtocol.STATE_PATH))
    }
}
