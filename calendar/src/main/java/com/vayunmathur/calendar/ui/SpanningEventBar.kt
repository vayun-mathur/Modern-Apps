package com.vayunmathur.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.contentColorOn
import com.vayunmathur.library.util.sharedText

/** Visual content rendered inside a [SpanningEventBar]. */
data class SpanningEventBarContent(
    val title: String,
    val color: Color,
    val contentDescription: String? = null,
    val leadingTime: String? = null,
    val titleSharedKey: Any? = null,
    val fontSizeSp: Float = 10f,
    val bold: Boolean = true,
)

/**
 * Continuous horizontal bar for an event spanning one or more day columns.
 *
 * Uses rounded corners where the event begins or ends inside the row and flat
 * square edges where it continues from the previous row or into the next row.
 */
@Composable
fun SpanningEventBar(
    segment: SpanSegment,
    content: SpanningEventBarContent,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val startCorner = if (segment.continuesFromPrevious) 0.dp else 8.dp
    val endCorner = if (segment.continuesToNext) 0.dp else 8.dp
    val shape =
        RoundedCornerShape(
            topStart = startCorner,
            bottomStart = startCorner,
            topEnd = endCorner,
            bottomEnd = endCorner,
        )
    val onEventColor = contentColorOn(content.color)

    Box(
        modifier =
            modifier
                .clip(shape)
                .background(content.color)
                .clickable(onClick = onClick)
                .semantics(mergeDescendants = true) {
                    content.contentDescription?.let { contentDescription = it }
                }.padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (content.leadingTime != null) {
                Text(
                    text = content.leadingTime,
                    color = onEventColor.copy(alpha = 0.85f),
                    fontSize = (content.fontSizeSp - 1f).sp,
                    lineHeight = (content.fontSizeSp + 2f).sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Text(
                text = content.title,
                color = onEventColor,
                fontSize = content.fontSizeSp.sp,
                fontWeight = if (content.bold) FontWeight.Bold else FontWeight.Normal,
                lineHeight = (content.fontSizeSp + 2f).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    if (content.titleSharedKey ==
                        null
                    ) {
                        Modifier
                    } else {
                        Modifier.sharedText(content.titleSharedKey)
                    },
            )
        }
    }
}
