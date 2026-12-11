package com.vayunmathur.notes.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import com.vayunmathur.library.ui.IconArrowDownward
import com.vayunmathur.library.ui.IconArrowUpward
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete

@Composable
fun BlockControls(
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        extra()
        IconButton(onClick = onMoveUp) {
            IconArrowUpward()
        }
        IconButton(onClick = onMoveDown) {
            IconArrowDownward()
        }
        IconButton(onClick = onDelete) { IconDelete() }
    }
}
