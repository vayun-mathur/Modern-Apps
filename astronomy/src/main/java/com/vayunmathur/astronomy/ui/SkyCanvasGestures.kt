package com.vayunmathur.astronomy.ui

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import com.vayunmathur.astronomy.domain.projection.GesturePanGate
import com.vayunmathur.astronomy.domain.projection.ViewState
import com.vayunmathur.astronomy.domain.projection.pannedBy
import com.vayunmathur.astronomy.domain.projection.zoomedAbout

/**
 * The sky canvas's transform gestures: one handler reports pinch and pan
 * together, so the channels are separated here. The zoom factor always
 * applies; the pan delta is gated behind the touch slop (see
 * [GesturePanGate]).
 *
 * While the device orientation drives the center ([followsDeviceOrientation]),
 * zoom alone changes only the field of view through [onFovChange] — the
 * center shift `zoomedAbout` computes to keep the centroid's sky point
 * fixed is discarded, because the sensors own the center — and only a pan
 * that crosses the slop is reported through [onViewChange] as a manual
 * view, taking manual control. Once manual, zoom and pan both apply to the
 * manual view exactly as the projection computes them.
 *
 * A second observer resets [panGate] whenever no pointer is down: this
 * Compose version's `detectTransformGestures` has no gesture start/end
 * hooks, and a moment with no pointer down is the boundary between
 * gestures.
 */
internal fun Modifier.skyViewGestures(
    panGate: GesturePanGate,
    viewState: () -> ViewState,
    followsDeviceOrientation: () -> Boolean,
    onFovChange: ((Float) -> Unit)?,
    onViewChange: (ViewState) -> Unit,
): Modifier =
    this
        .pointerInput(Unit) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                val start = viewState()
                var zoomed = start
                if (zoom != 1f) zoomed = zoomed.zoomedAbout(centroid, zoom)
                if (followsDeviceOrientation()) {
                    val panToApply = panGate.consumePan(pan)
                    if (panToApply != Offset.Zero) {
                        // Deliberate pan: zoom and the released pan together
                        // become the manual view.
                        val transformed = zoomed.pannedBy(panToApply)
                        if (transformed != start) onViewChange(transformed)
                    } else if (zoomed.fovDeg != start.fovDeg) {
                        if (onFovChange != null) {
                            onFovChange(zoomed.fovDeg)
                        } else {
                            onViewChange(start.copy(fovDeg = zoomed.fovDeg))
                        }
                    }
                } else {
                    var transformed = zoomed
                    if (pan != Offset.Zero) transformed = transformed.pannedBy(pan)
                    if (transformed != start) onViewChange(transformed)
                }
            }
        }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.none { it.pressed }) panGate.beginGesture()
                }
            }
        }
