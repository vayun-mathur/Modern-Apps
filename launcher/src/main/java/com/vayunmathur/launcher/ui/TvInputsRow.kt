package com.vayunmathur.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconHdmi
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedFloat
import com.vayunmathur.launcher.platform.TvHdmiInput

/**
 * The Inputs row: one wide chip per HDMI input, on the same six-column grid
 * as the Apps banners so D-pad Up/Down keeps the column. The row is only
 * composed when the TV reports inputs — no empty placeholder row.
 */
@Composable
fun TvInputsRow(
    inputs: List<TvHdmiInput>,
    onOpenInput: (String) -> Unit,
) {
    if (inputs.isEmpty()) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(TvHomeDesign.TileGap),
        modifier = Modifier.fillMaxWidth(),
    ) {
        for (input in inputs) {
            key(input.id) {
                TvInputChip(
                    label = input.label,
                    onClick = { onOpenInput(input.id) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        repeat((6 - inputs.size).coerceAtLeast(0)) {
            Box(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun TvInputChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val scale = animatedFloat(if (focused) TvHomeDesign.FocusScale else 1f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(TvHomeDesign.ActionTileHeight)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(
                if (focused) Modifier.shadow(14.dp, MaterialTheme.shapes.largeIncreased) else Modifier,
            )
            .clip(MaterialTheme.shapes.largeIncreased)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            // Constant geometry in both states: the focused ring's 3dp + 3dp padding +
            // 3dp layers are always present (transparent when unfocused, only the faint
            // 1dp edge shows), so gaining focus never remeasures this tile or its row
            // neighbours — previously the focused-only padding(3.dp) shrank the content
            // box on every D-pad move across the row.
            .border(1.dp, Color(0x22FFFFFF), MaterialTheme.shapes.largeIncreased)
            .border(
                width = 3.dp,
                color = if (focused) Color.Black else Color.Transparent,
                shape = MaterialTheme.shapes.largeIncreased,
            )
            .padding(3.dp)
            .border(
                width = 3.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = MaterialTheme.shapes.largeIncreased,
            )
            .onFocusChanged { focused = it.isFocused }
            .semantics(mergeDescendants = true) {}
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
    ) {
        IconHdmi(modifier = Modifier.size(30.dp), tint = Color.White)
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}
