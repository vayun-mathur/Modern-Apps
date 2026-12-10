package com.vayunmathur.games.wordmaker.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

@Composable
fun SurfaceText(
    modifier: Modifier,
    surfaceShape: Shape,
    surfaceColor: Color,
    text: String,
    textModifier: Modifier,
    fontWeight: FontWeight? = null,
    fontSize: TextUnit = TextUnit.Unspecified,
    surfaceSize: Dp?,
    textColor: Color = Color.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val modifier2 = if (surfaceSize != null) modifier.size(surfaceSize) else modifier
    Surface(modifier2, surfaceShape, surfaceColor) {
        Box(if (surfaceSize == null) Modifier else Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = text,
                modifier = textModifier,
                color = textColor,
                fontWeight = fontWeight,
                fontSize = fontSize,
                lineHeight = lineHeight,
                maxLines = maxLines,
                overflow = overflow,
            )
        }
    }
}
