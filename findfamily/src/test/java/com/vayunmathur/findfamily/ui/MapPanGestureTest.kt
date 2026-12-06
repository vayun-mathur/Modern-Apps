package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.library.map.CameraPosition
import com.vayunmathur.library.map.CameraState
import com.vayunmathur.library.map.GeoPoint
import com.vayunmathur.library.map.VectorMap
import com.vayunmathur.library.ui.DynamicTheme
import kotlin.test.Test
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression: a drag on the FindFamily map must move the camera.
 *
 * The Material 3 `BottomSheetScaffold` previously hosting this page consumed
 * drag gestures over the whole content area, so `CameraState.onGesture`
 * never ran: the Compose people overlay (positioned from the camera) could
 * move while the native basemap never re-rendered panned, and in practice
 * no drag moved the map at all. `VectorMap` alone always panned (first
 * test, the control); the page host was the blocker.
 */
@RunWith(RobolectricTestRunner::class)
class MapPanGestureTest {
    @get:Rule val rule = createComposeRule()

    @Test fun swipeOnVectorMapAlonePansCamera() {
        var camera: CameraState? = null
        rule.setContent {
            DynamicTheme {
                val cam = remember { CameraState(CameraPosition(GeoPoint(0.0, 0.0), 10.0)) }
                camera = cam
                VectorMap(cameraState = cam)
            }
        }
        rule.waitForIdle()
        val before = camera!!.position.target
        rule.onRoot().performTouchInput {
            swipe(Offset(60f, 200f), Offset(260f, 200f), 400)
        }
        rule.waitForIdle()
        assertNotEquals(before, camera!!.position.target)
    }

    @Test fun swipeOnMapInsideMainPageContentPansCamera() {
        var camera: CameraState? = null
        rule.setContent {
            DynamicTheme {
                val cam = remember { CameraState(CameraPosition(GeoPoint(0.0, 0.0), 10.0)) }
                camera = cam
                MainPageContent(
                    state = MainPageUiState(),
                    familyActions = FamilyListActions.Noop,
                    actions = MainPageActions.Noop,
                    map = {
                        Box(Modifier.fillMaxSize()) {
                            VectorMap(cameraState = cam)
                        }
                    },
                )
            }
        }
        rule.waitForIdle()
        val before = camera!!.position.target
        // Swipe in the map area above the sheet peek (the sheet rests at
        // the bottom of the window; the map fills the rest).
        rule.onRoot().performTouchInput {
            swipe(Offset(60f, 120f), Offset(260f, 120f), 400)
        }
        rule.waitForIdle()
        assertNotEquals(before, camera!!.position.target)
    }
}
