package com.vayunmathur.photos.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.toOffset
import com.vayunmathur.photos.domain.FaceDragTarget
import com.vayunmathur.photos.domain.FaceGridSlot
import com.vayunmathur.photos.domain.resolveFaceDragTarget
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Stable
internal class PeopleGridDragState(val gridState: LazyGridState) {
    var draggingKey by mutableStateOf<Long?>(null)
    var draggingIndex by mutableIntStateOf(-1)
    var mergeTargetKey by mutableStateOf<Long?>(null)
    var draggingItemOffset by mutableStateOf(Offset.Zero)
    var draggingItemInitialOffset = Offset.Zero

    val draggingItemTranslation: Offset
        get() {
            val key = draggingKey ?: return Offset.Zero
            val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
                ?: return Offset.Zero
            return draggingItemInitialOffset + draggingItemOffset - info.offset.toOffset()
        }

    fun start(key: Long, index: Int, initialOffset: Offset) {
        draggingKey = key
        draggingIndex = index
        mergeTargetKey = null
        draggingItemInitialOffset = initialOffset
        draggingItemOffset = Offset.Zero
    }

    fun clear() {
        draggingKey = null
        draggingIndex = -1
        mergeTargetKey = null
        draggingItemOffset = Offset.Zero
    }

    fun evaluateTarget(
        onReorderSwap: (from: Int, to: Int) -> Unit,
        onMergeTargetEntered: () -> Unit,
        onReordered: () -> Unit,
    ) {
        val key = draggingKey ?: return
        val visible = gridState.layoutInfo.visibleItemsInfo
        val dragging = visible.firstOrNull { it.key == key } ?: return
        // Wait for Compose layout to reflect any pending swap before evaluating again.
        if (dragging.index != draggingIndex) return

        val center = draggingItemInitialOffset + draggingItemOffset +
            Offset(dragging.size.width / 2f, dragging.size.height / 2f)
        val slots = visible.mapNotNull { info ->
            val id = info.key as? Long ?: return@mapNotNull null
            FaceGridSlot(
                key = id,
                index = info.index,
                left = info.offset.x.toFloat(),
                top = info.offset.y.toFloat(),
                width = info.size.width.toFloat(),
                height = info.size.height.toFloat(),
            )
        }
        when (val hit = resolveFaceDragTarget(center.x, center.y, key, draggingIndex, slots)) {
            is FaceDragTarget.Merge -> {
                if (mergeTargetKey != hit.targetKey) {
                    mergeTargetKey = hit.targetKey
                    onMergeTargetEntered()
                }
            }
            is FaceDragTarget.Reorder -> {
                mergeTargetKey = null
                val from = draggingIndex
                if (hit.toIndex != from) {
                    draggingIndex = hit.toIndex
                    onReorderSwap(from, hit.toIndex)
                    onReordered()
                }
            }
            FaceDragTarget.None -> mergeTargetKey = null
        }
    }

    suspend fun autoScrollStep(
        onReorderSwap: (from: Int, to: Int) -> Unit,
        onMergeTargetEntered: () -> Unit,
        onReordered: () -> Unit,
    ) {
        val key = draggingKey ?: return
        val layout = gridState.layoutInfo
        val dragging = layout.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val top = draggingItemInitialOffset.y + draggingItemOffset.y
        val bottom = top + dragging.size.height
        val edge = dragging.size.height.toFloat().coerceAtLeast(64f)
        val delta = when {
            top < layout.viewportStartOffset + edge -> -AUTO_SCROLL_STEP_PX
            bottom > layout.viewportEndOffset - edge -> AUTO_SCROLL_STEP_PX
            else -> 0f
        }
        if (delta != 0f) {
            gridState.scrollBy(delta)
            evaluateTarget(onReorderSwap, onMergeTargetEntered, onReordered)
        }
    }
}

internal fun Modifier.peopleDragGesture(
    dragState: PeopleGridDragState,
    key: Long,
    onDragStarted: () -> Unit,
    onReorderSwap: (from: Int, to: Int) -> Unit,
    onMergeTargetEntered: () -> Unit,
    onReordered: () -> Unit,
    onDragReleased: (committed: Boolean) -> Unit,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    val started by rememberUpdatedState(onDragStarted)
    val swap by rememberUpdatedState(onReorderSwap)
    val mergeEntered by rememberUpdatedState(onMergeTargetEntered)
    val reordered by rememberUpdatedState(onReordered)
    val released by rememberUpdatedState(onDragReleased)

    pointerInput(dragState, key) {
        val slop = viewConfiguration.touchSlop
        val longPressMillis = viewConfiguration.longPressTimeoutMillis

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            if (!awaitPeopleLongPress(down, slop, longPressMillis)) return@awaitEachGesture

            val info = dragState.gridState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.key == key } ?: return@awaitEachGesture
            dragState.start(key, info.index, info.offset.toOffset())
            started()

            var committed = false
            try {
                scrollJob?.cancel()
                scrollJob = scope.launch {
                    while (isActive && dragState.draggingKey != null) {
                        dragState.autoScrollStep(swap, mergeEntered, reordered)
                        delay(16)
                    }
                }
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    dragState.draggingItemOffset += change.position - change.previousPosition
                    dragState.evaluateTarget(swap, mergeEntered, reordered)
                    if (!change.pressed) {
                        committed = true
                        break
                    }
                }
            } finally {
                scrollJob?.cancel()
                scrollJob = null
                released(committed)
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitPeopleLongPress(
    down: PointerInputChange,
    slop: Float,
    longPressMillis: Long,
): Boolean {
    var totalDx = 0f
    var totalDy = 0f
    return try {
        withTimeout(longPressMillis) {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                totalDx += change.position.x - change.previousPosition.x
                totalDy += change.position.y - change.previousPosition.y
                if (!change.pressed || abs(totalDx) > slop || abs(totalDy) > slop) break
            }
        }
        false
    } catch (_: PointerEventTimeoutCancellationException) {
        true
    }
}

private const val AUTO_SCROLL_STEP_PX = 24f
