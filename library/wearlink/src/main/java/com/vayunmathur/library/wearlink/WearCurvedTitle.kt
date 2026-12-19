package com.vayunmathur.library.wearlink

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.AnchorType
import androidx.wear.compose.foundation.CurvedLayout
import androidx.wear.compose.foundation.CurvedModifier
import androidx.wear.compose.foundation.CurvedTextStyle
import androidx.wear.compose.foundation.sizeIn
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeTextDefaults
import androidx.wear.compose.material.curvedText

private const val MAX_TITLE_SWEEP_DEGREES = 115f

/**
 * Watch screen title rendered along the top curved bezel arc (12 o'clock) on
 * round displays, or centred at the top on square displays, with no clock time
 * or separator. A compact top background scrim keeps the title legible as list
 * items scroll underneath.
 */
@Composable
fun WearCurvedTitle(
    title: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colors.onBackground,
) {
    if (title.isBlank()) return
    val textStyle = TimeTextDefaults.timeTextStyle(color = color)
    val background = MaterialTheme.colors.background
    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            0f to background,
                            0.65f to background.copy(alpha = 0.85f),
                            1f to Color.Transparent,
                        ),
                    ),
        )
        if (LocalConfiguration.current.isScreenRound) {
            CurvedLayout(
                anchor = 270f,
                anchorType = AnchorType.Center,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(TimeTextDefaults.ContentPadding)
                        .semantics { heading() },
            ) {
                curvedText(
                    text = title,
                    style = CurvedTextStyle(textStyle),
                    overflow = TextOverflow.Ellipsis,
                    modifier = CurvedModifier.sizeIn(maxSweepDegrees = MAX_TITLE_SWEEP_DEGREES),
                )
            }
        } else {
            Text(
                text = title,
                style = textStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(top = 6.dp, start = 16.dp, end = 16.dp)
                        .semantics { heading() },
            )
        }
    }
}
