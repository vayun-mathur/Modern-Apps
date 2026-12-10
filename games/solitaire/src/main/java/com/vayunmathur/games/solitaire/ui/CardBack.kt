package com.vayunmathur.games.solitaire.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Surface

@Composable
fun CardBack(
    modifier: Modifier = Modifier,
    cardWidth: Dp = CARD_WIDTH,
    cardHeight: Dp = CARD_HEIGHT,
) {
    val scale = cardWidth.value / CARD_WIDTH.value
    val cornerSize = (8 * scale).dp
    Surface(
        modifier = modifier
            .width(cardWidth)
            .height(cardHeight),
        shape = RoundedCornerShape(cornerSize),
        color = Color(0xFF1565C0),
        border = BorderStroke(1.dp, Color.Black),
    ) {
        Box(
            Modifier
                .padding((4 * scale).dp)
                .background(Color(0xFF0D47A1), RoundedCornerShape((4 * scale).dp)),
        )
    }
}
