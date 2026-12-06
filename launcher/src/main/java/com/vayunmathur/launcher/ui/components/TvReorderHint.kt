package com.vayunmathur.launcher.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedFloat

/** Fixed slot for the contextual hint. Always composed at the same height. */
val TvHintSlot = 30.dp

/**
 * Contextual hint under the header. Always composed at [TvHintSlot] so showing
 * or hiding the text never moves the rows — the label cross-fades instead.
 *
 * Idle text is the discoverability path: until the edit hint has been acted
 * on it teaches hold-OK/MENU and Reorder; afterwards it retires to blank so
 * the home stays quiet. Moving and armed states keep their task instructions.
 */
@Composable
fun TvReorderHint(
    moving: Boolean,
    armed: Boolean,
    editHintSeen: Boolean = true,
) {
    Box(
        modifier = Modifier.fillMaxWidth().height(TvHintSlot),
        contentAlignment = Alignment.CenterStart,
    ) {
        val text = when {
            moving -> "Arrows move • OK drops • Back cancels"
            armed -> "OK picks up • Arrows move • OK drops • Back done"
            !editHintSeen -> "OK opens • Hold OK or MENU for options • Reorder is in More"
            else -> ""
        }
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = Color(0xB8FFFFFF),
            maxLines = 1,
            modifier = Modifier.alpha(animatedFloat(if (text.isEmpty()) 0f else 1f)),
            overflow = TextOverflow.Ellipsis,
        )
    }
}
