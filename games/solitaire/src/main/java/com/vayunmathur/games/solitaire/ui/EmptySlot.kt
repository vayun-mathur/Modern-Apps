package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.Text

@Composable
fun EmptySlot(
    modifier: Modifier = Modifier,
    label: String = "",
    labelColor: Color = Color.Gray,
    cardWidth: Dp = CARD_WIDTH,
    cardHeight: Dp = CARD_HEIGHT,
) {
    val scale = cardWidth.value / CARD_WIDTH.value
    val cornerSize = (8 * scale).dp
    val dashedStroke = Stroke(
        width = 2f,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)),
    )
    Box(
        modifier = modifier
            .width(cardWidth)
            .height(cardHeight)
            .drawBehind {
                drawRoundRect(
                    color = Color.Gray,
                    style = dashedStroke,
                    cornerRadius = CornerRadius(cornerSize.toPx()),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (label.isNotEmpty()) {
            Text(
                label,
                color = labelColor,
                fontSize = (16 * scale).sp,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
