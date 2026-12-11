package com.vayunmathur.pdf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun CropScreenSection(
    offset: Offset,
    cornerLabel: String = "",
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
    onDrag: (Offset) -> Unit,
) {
    val density = LocalDensity.current
    val touchSize = 48.dp
    val visualSize = 24.dp
    val touchRadiusPx = with(density) { (touchSize / 2).toPx() }
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .offset { IntOffset((offset.x - touchRadiusPx).roundToInt(), (offset.y - touchRadiusPx).roundToInt()) }
                .size(touchSize)
                .then(
                    if (cornerLabel.isNotEmpty()) {
                        Modifier.semantics { contentDescription = cornerLabel }
                    } else {
                        Modifier
                    },
                ).pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { currentOnDragStart() },
                        onDragEnd = { currentOnDragEnd() },
                        onDragCancel = { currentOnDragEnd() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            currentOnDrag(dragAmount)
                        },
                    )
                },
    ) {
        Box(
            Modifier
                .size(visualSize)
                .background(Color.White, CircleShape),
        )
    }
}
