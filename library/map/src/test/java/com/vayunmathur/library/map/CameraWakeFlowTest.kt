package com.vayunmathur.library.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The renderer is woken by [cameraWakeFlow] and nothing else while the user
 * drags: a pan that does not emit there leaves the basemap frozen at the old
 * centre while the Compose overlays (projected from the same camera) move —
 * the exact split seen on device in FindFamily, which pushes no puck, route
 * or renderer markers that would wake the loop by accident.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CameraWakeFlowTest {

    private val scope = TestScope(UnconfinedTestDispatcher())

    @Test fun panEmitsCameraWake() = scope.runTest {
        val camera = CameraState(CameraPosition(GeoPoint(-122.4194, 37.7749), 14.0))
        camera.setViewport(Size(400f, 800f))
        val emissions = mutableListOf<Any?>()
        val job = launch { cameraWakeFlow(camera).collect { emissions.add(it) } }
        testScheduler.advanceUntilIdle()
        val settled = emissions.size
        assertTrue(settled >= 1, "the flow must emit its initial camera")

        val before = camera.position.target
        camera.onGesture(
            centroidDp = Offset(200f, 400f),
            panDp = Offset(-100f, 0f),
            zoomChange = 1f,
            minZoom = 0.0,
            maxZoom = 20.0,
            scrollEnabled = true,
            zoomEnabled = true,
            rotateEnabled = false,
        )
        Snapshot.sendApplyNotifications()
        testScheduler.advanceUntilIdle()

        assertTrue(camera.position.target != before, "the gesture must move the camera")
        assertTrue(
            emissions.size > settled,
            "a pan must emit a camera wake (was $settled, now ${emissions.size}); " +
                "without it the tile renderer is never invalidated",
        )
        // The marker projection moves opposite the pan by the drag delta:
        // the same single camera both render paths read.
        val projectedBefore = Projection(before, 14.0, 400f, 800f)
            .screenLocationFromPosition(GeoPoint(-122.4194, 37.7749))
        val projectedAfter = camera.projection!!.screenLocationFromPosition(GeoPoint(-122.4194, 37.7749))
        assertEquals(projectedBefore.x.value - 100f, projectedAfter.x.value, 0.01f)
        job.cancel()
    }

    @Test fun zoomEmitsCameraWake() = scope.runTest {
        val camera = CameraState(CameraPosition(GeoPoint(-122.4194, 37.7749), 14.0))
        camera.setViewport(Size(400f, 800f))
        val emissions = mutableListOf<Any?>()
        val job = launch { cameraWakeFlow(camera).collect { emissions.add(it) } }
        testScheduler.advanceUntilIdle()
        val settled = emissions.size
        camera.onGesture(
            centroidDp = Offset(200f, 400f),
            panDp = Offset.Zero,
            zoomChange = 2f,
            minZoom = 0.0,
            maxZoom = 20.0,
            scrollEnabled = true,
            zoomEnabled = true,
            rotateEnabled = false,
        )
        Snapshot.sendApplyNotifications()
        testScheduler.advanceUntilIdle()
        assertTrue(emissions.size > settled, "a zoom must emit a camera wake")
        job.cancel()
    }
}
