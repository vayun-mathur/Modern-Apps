package com.vayunmathur.education.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.education.domain.MatchingQuestion
import kotlin.math.roundToInt

/**
 * K-2 drag-and-drop matching: drag each right-hand chip onto its matching
 * left-hand target. Correct drops lock in; wrong drops gently snap back
 * (no penalty). [onSolved] fires once every target is correctly matched.
 */
@Composable
fun K2DragMatch(question: MatchingQuestion, enabled: Boolean, onSolved: () -> Unit) {
    // Keyed by question: advancing to a second matching question reuses this
    // slot, and stale `assigned`/bounds would leave it pre-solved yet stuck.
    val targetBounds = remember(question.id) { mutableStateMapOf<Int, Rect>() }
    val chipBounds = remember(question.id) { mutableStateMapOf<Int, Rect>() }
    val dragOffset = remember(question.id) { mutableStateMapOf<Int, Offset>() }
    // left target index -> assigned right index (correct only)
    val assigned = remember(question.id) { mutableStateMapOf<Int, Int>() }

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 360.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Targets (left)
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            question.left.forEachIndexed { li, text ->
                val matchedRight = assigned[li]
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { targetBounds[li] = it.boundsInRoot() },
                    colors = CardDefaults.cardColors(
                        containerColor = if (matchedRight != null) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (matchedRight != null) "$text  ✓" else text,
                            fontSize = 28.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Draggable chips (right)
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            question.right.forEachIndexed { ri, text ->
                if (assigned.containsValue(ri)) return@forEachIndexed
                key(ri) {
                    val offset = dragOffset[ri] ?: Offset.Zero
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                            .onGloballyPositioned { chipBounds[ri] = it.boundsInRoot() }
                            .pointerInput(question.id, ri, enabled) {
                                if (!enabled) return@pointerInput
                                detectDragGestures(
                                    onDrag = { change, delta ->
                                        dragOffset[ri] = (dragOffset[ri] ?: Offset.Zero) + delta
                                        change.consume()
                                    },
                                    onDragCancel = {
                                        dragOffset[ri] = Offset.Zero
                                    },
                                    onDragEnd = {
                                        val center = chipBounds[ri]?.center
                                        val hit = center?.let { c ->
                                            targetBounds.entries.firstOrNull { it.value.contains(c) }?.key
                                        }
                                        if (hit != null &&
                                            !assigned.containsKey(hit) &&
                                            question.correctRightForLeft.getOrNull(hit) == ri
                                        ) {
                                            assigned[hit] = ri
                                            if (assigned.size == question.left.size) onSolved()
                                        } else {
                                            dragOffset[ri] = Offset.Zero
                                        }
                                    },
                                )
                            },
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text,
                                fontSize = 28.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
