package com.vayunmathur.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.camera.R
import com.vayunmathur.camera.domain.ZoomScrubRouter
import com.vayunmathur.camera.platform.formatZoomLabel
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.CancellationException

/** Horizontal extent of one ZoomBar chip in the bar, for tap resolution. */
private data class ZoomChipBounds(val ratio: Float, val left: Float, val right: Float)

/** The chip at [xPx], or the nearest chip when [xPx] falls in a gap/padding. */
private fun zoomChipAt(bounds: Collection<ZoomChipBounds>, xPx: Float): Float? =
    bounds.minByOrNull { chip ->
        when {
            xPx < chip.left -> chip.left - xPx
            xPx > chip.right -> xPx - chip.right
            else -> 0f
        }
    }?.ratio

@Composable
internal fun ZoomBar(
    currentZoom: Float,
    zoomLevels: List<Pair<String, Float>>,
    onZoomSelected: (Float) -> Unit,
    modifier: Modifier = Modifier,
    // Device zoom range (session zoomRatioRange) the scrub traverses;
    // defaults to the offered levels' span for previews/tests without a
    // live session.
    zoomRange: Pair<Float, Float> =
        (zoomLevels.minOfOrNull { it.second } ?: 1f) to (zoomLevels.maxOfOrNull { it.second } ?: 1f),
    // Live in-scrub ratios (applied continuously, no committed side
    // effects); chip taps and the scrub's final ratio go through
    // [onZoomSelected] as committed zoom. Defaults to [onZoomSelected]
    // for previews/tests without a live session.
    onZoomLive: (Float) -> Unit = onZoomSelected,
    // Glyph rotation for the physical device orientation: the numbers
    // rotate in place like the other chrome, the bar layout does not.
    iconRotation: Float = 0f,
) {
    // Insert the live zoom ratio between the two fixed levels it falls between,
    // unless it already matches one of the listed options.
    val liveDisplayLevels = remember(zoomLevels, currentZoom) {
        if (zoomLevels.any { kotlin.math.abs(it.second - currentZoom) < 0.05f }) {
            zoomLevels
        } else {
            val entry = formatZoomLabel(currentZoom) to currentZoom
            val insertAt = zoomLevels.indexOfFirst { it.second > currentZoom }
            if (insertAt < 0) zoomLevels + entry
            else zoomLevels.toMutableList().apply { add(insertAt, entry) }
        }
    }
    // While scrubbing, the chip set is frozen at its drag-start shape:
    // inserting/removing the live-ratio chip mid-scrub resized the row
    // under the finger and made the bar itself jitter, even though the
    // ratio mapping (frozen width + anchor) was stable.
    var frozenLevels by remember { mutableStateOf<List<Pair<String, Float>>?>(null) }
    val displayLevels = frozenLevels ?: liveDisplayLevels
    // Latest values for the long-lived gesture handler below.
    val currentOnZoomSelected by rememberUpdatedState(onZoomSelected)
    val currentOnZoomLive by rememberUpdatedState(onZoomLive)
    val currentZoomRange by rememberUpdatedState(zoomRange)
    val currentZoomState by rememberUpdatedState(currentZoom)
    val currentDisplayLevels by rememberUpdatedState(liveDisplayLevels)
    var chipBounds by remember { mutableStateOf<List<ZoomChipBounds>>(emptyList()) }
    val currentChipBounds by rememberUpdatedState(chipBounds)
    Row(
        modifier = modifier
            .background(Color(0x99000000), androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
            // One gesture handler for the whole bar (the PreviewGestureRouter
            // lesson: two competing detectors race). Past the touch slop a
            // horizontal drag is a continuous RELATIVE scrub — the ratio
            // anchored at drag start is scaled log-scale by the drag delta
            // (never by the finger's absolute position, so touch-down alone
            // emits nothing and a small move never jumps) and is applied
            // live through onZoomLive (CameraViewModel.setZoomRatioLive:
            // clamping and the panorama/photosphere zoom lock, but no
            // lens-stop sync or persistence mid-scrub); the release
            // commits the final ratio through onZoomSelected, and a
            // release without scrubbing selects
            // the chip under the finger. Chips carry only a semantics click
            // action (accessibility / test clicks), no touch detector of
            // their own.
            .pointerInput(Unit) {
                val router = ZoomScrubRouter(
                    onZoom = { currentOnZoomLive(it) },
                    onCommit = { currentOnZoomSelected(it) },
                )
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val (minZoom, maxZoom) = currentZoomRange
                    router.updateZoomRange(minZoom, maxZoom)
                    frozenLevels = currentDisplayLevels
                    router.dragStart(down.position.x, size.width.toFloat(), currentZoomState)
                    var completed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            router.dragTo(pressed[0].position.x, viewConfiguration.touchSlop)
                            if (router.isScrubbing) event.changes.forEach { it.consume() }
                        }
                        // dragEnd commits a scrub's final ratio (lens-stop
                        // sync + persistence run there, once); a release
                        // without scrubbing selects the chip under the finger.
                        val wasScrub = router.dragEnd()
                        completed = true
                        frozenLevels = null
                        if (!wasScrub) {
                            zoomChipAt(currentChipBounds, down.position.x)
                                ?.let { currentOnZoomSelected(it) }
                        }
                    } catch (e: CancellationException) {
                        router.dragCancel()
                        frozenLevels = null
                        throw e
                    } finally {
                        if (!completed) {
                            router.dragCancel()
                            frozenLevels = null
                        }
                    }
                }
            }
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        displayLevels.forEachIndexed { index, (label, ratio) ->
            val isSelected = kotlin.math.abs(currentZoom - ratio) < 0.05f
            val chipDescription = stringResource(R.string.a11y_zoom_level, label)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .onGloballyPositioned { coordinates ->
                        val bounds = ZoomChipBounds(
                            ratio = ratio,
                            left = coordinates.positionInParent().x,
                            right = coordinates.positionInParent().x + coordinates.size.width,
                        )
                        val previous = chipBounds.getOrNull(index)
                        if (previous != bounds || chipBounds.size != displayLevels.size) {
                            chipBounds = chipBounds.toMutableList().apply {
                                while (size <= index) add(bounds)
                                set(index, bounds)
                            }.take(displayLevels.size)
                        }
                    }
                    .semantics {
                        contentDescription = chipDescription
                        role = Role.Tab
                        selected = isSelected
                        onClick(label = chipDescription) { onZoomSelected(ratio); true }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .selectedPill(isSelected, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (isSelected) Color.White else Color(0xFFBBBBBB),
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.rotate(iconRotation),
                    )
                }
            }
        }
    }
}
